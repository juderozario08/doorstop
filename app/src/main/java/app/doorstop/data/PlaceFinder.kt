package app.doorstop.data

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Location
import android.os.SystemClock
import app.doorstop.core.HomeSpot
import app.doorstop.core.Place
import app.doorstop.core.PlaceFix
import app.doorstop.core.RulesEngine
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val TIMEOUT = 5_000L

fun Context.hasFineLocation() = checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED
private fun Context.hasAnyLocation() =
    hasFineLocation() || checkSelfPermission(ACCESS_COARSE_LOCATION) == PERMISSION_GRANTED

/** One balanced-power request. No answer within five seconds counts as home. */
suspend fun Context.findPlace(home: HomeSpot?, notBefore: Long): PlaceFix {
    val now = SystemClock.elapsedRealtime()
    val location = home?.let {
        currentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, (now - notBefore).coerceIn(0, RulesEngine.LOCATION_REUSE), TIMEOUT)
    } ?: return PlaceFix(Place.HOME, SystemClock.elapsedRealtime(), assumed = true)
    val takenAt = maxOf(location.elapsedRealtimeNanos / 1_000_000, notBefore)
    return PlaceFix(RulesEngine.placeOf(home, location.latitude, location.longitude, location.accuracy), takenAt)
}

/** Used only when saving the home location, where accuracy matters more than power. */
suspend fun Context.preciseLocation(): Location? = currentLocation(Priority.PRIORITY_HIGH_ACCURACY, 0, 20_000)

@SuppressLint("MissingPermission")
private suspend fun Context.currentLocation(priority: Int, maxAge: Long, timeout: Long): Location? {
    if (!hasAnyLocation()) return null
    val request = CurrentLocationRequest.Builder()
        .setPriority(priority)
        .setMaxUpdateAgeMillis(maxAge)
        .setDurationMillis(timeout)
        .build()
    return withTimeoutOrNull(timeout) {
        suspendCancellableCoroutine { cont ->
            val cancel = CancellationTokenSource()
            cont.invokeOnCancellation { cancel.cancel() }
            LocationServices.getFusedLocationProviderClient(this@currentLocation)
                .getCurrentLocation(request, cancel.token)
                .addOnCompleteListener { if (cont.isActive) cont.resume(if (it.isSuccessful) it.result else null) }
        }
    }
}
