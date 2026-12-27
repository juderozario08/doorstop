package app.doorstop.data

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import app.doorstop.core.HomeSpot
import app.doorstop.core.Place
import app.doorstop.core.PlaceFix
import app.doorstop.core.RulesEngine
import app.doorstop.core.RulesEngine.MINUTE
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TIMEOUT = 10_000L
private const val GOOD_ACCURACY_M = 150f
private const val LAST_KNOWN_MAX_AGE = 2 * 60 * MINUTE

fun Context.hasFineLocation() = checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED
fun Context.isLocationOn() = LocationManagerCompat.isLocationEnabled(getSystemService(LocationManager::class.java))

/**
 * Finds out whether the phone is at home. With no home saved, nowhere is home.
 * Home is assumed only when location is off, not allowed, or has given nothing for hours.
 */
suspend fun Context.findPlace(home: HomeSpot?, notBefore: Long): PlaceFix {
    val now = SystemClock.elapsedRealtime()
    if (home == null) return PlaceFix(Place.ELSEWHERE, now)
    val location = if (hasFineLocation() && isLocationOn()) {
        quickLocation((now - notBefore).coerceIn(0, RulesEngine.LOCATION_REUSE)) ?: lastKnownLocation()
    } else null
    if (location == null) return PlaceFix(Place.HOME, SystemClock.elapsedRealtime(), assumed = true)
    val place = RulesEngine.placeOf(home, location.latitude, location.longitude, location.accuracy)
    return PlaceFix(place, maxOf(location.elapsedRealtimeNanos / 1_000_000, notBefore))
}

/** Used only when saving the home location, where accuracy matters more than speed. */
suspend fun Context.preciseLocation(): Location? = currentLocation(Priority.PRIORITY_HIGH_ACCURACY, 0, 20_000)

/**
 * Asks for a Wi-Fi or cell fix and a GPS fix together and takes the first good one. The first usually
 * answers in a moment, which ends the GPS request too. Failing that, the best vague answer is used.
 */
private suspend fun Context.quickLocation(maxAge: Long): Location? {
    var best: Location? = null
    channelFlow {
        for (priority in listOf(Priority.PRIORITY_BALANCED_POWER_ACCURACY, Priority.PRIORITY_HIGH_ACCURACY)) {
            launch { currentLocation(priority, maxAge, TIMEOUT)?.let { send(it) } }
        }
    }.firstOrNull { found ->
        if (best.let { it == null || found.accuracy < it.accuracy }) best = found
        found.accuracy <= GOOD_ACCURACY_M
    }
    return best
}

/** Deep inside a building there may be no new fix, but the phone usually knows where it was recently. */
@SuppressLint("MissingPermission")
private suspend fun Context.lastKnownLocation(): Location? {
    val manager = getSystemService(LocationManager::class.java)
    val known = manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) } +
        listOfNotNull(withTimeoutOrNull(1_000) { fused().lastLocation.awaitOrNull() })
    val oldest = SystemClock.elapsedRealtime() - LAST_KNOWN_MAX_AGE
    return known.maxByOrNull { it.elapsedRealtimeNanos }?.takeIf { it.elapsedRealtimeNanos / 1_000_000 >= oldest }
}

@SuppressLint("MissingPermission")
private suspend fun Context.currentLocation(priority: Int, maxAge: Long, timeout: Long): Location? {
    if (!hasFineLocation()) return null
    val request = CurrentLocationRequest.Builder()
        .setPriority(priority)
        .setMaxUpdateAgeMillis(maxAge)
        .setDurationMillis(timeout)
        .build()
    val cancel = CancellationTokenSource()
    return withTimeoutOrNull(timeout) { fused().getCurrentLocation(request, cancel.token).awaitOrNull(cancel) }
}

private fun Context.fused() = LocationServices.getFusedLocationProviderClient(this)

private suspend fun Task<Location>.awaitOrNull(cancel: CancellationTokenSource? = null): Location? =
    suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel?.cancel() }
        addOnCompleteListener { if (cont.isActive) cont.resume(if (it.isSuccessful) it.result else null) }
    }
