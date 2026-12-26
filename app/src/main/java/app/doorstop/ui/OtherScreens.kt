package app.doorstop.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.doorstop.core.Change
import app.doorstop.core.GateState
import app.doorstop.core.HomeSpot
import app.doorstop.core.Place
import app.doorstop.core.RulesEngine
import app.doorstop.core.Setting
import app.doorstop.data.Outcome
import app.doorstop.data.hasFineLocation
import app.doorstop.data.preciseLocation
import app.doorstop.repository
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun PickerScreen(state: GateState, onBack: () -> Unit, onPick: (String) -> Unit) {
    val context = LocalContext.current
    val apps by produceState<List<InstalledApp>?>(null) { value = context.installedApps() }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = apps?.filter { it.pkg !in state.apps && it.label.contains(query.trim(), ignoreCase = true) }

    Page("Add an app", onBack) {
        item { OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search") }, singleLine = true) }
        when {
            shown == null -> item { Note("Loading apps") }
            shown.isEmpty() -> item { Note("No apps match.") }
            else -> items(shown, key = { it.pkg }) { app -> AppRow(app.pkg, app.label, null) { onPick(app.pkg) } }
        }
    }
}

private const val MAX_HOME_ERROR_M = 100

@Composable
fun HomeLocationScreen(state: GateState, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = state.home
    var radius by rememberSaveable { mutableStateOf((saved?.radiusM ?: 150).toString()) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val radiusM = radius.toIntOrNull()?.takeIf { it in 50..2000 }

    fun save(spot: HomeSpot) {
        context.repository.submit(listOf(Change(Setting.HOME_LOCATION, "", RulesEngine.encode(spot))))
        message = if (saved == null) "Home saved." else "Change queued. It takes effect in 24 hours."
    }

    fun useCurrent() {
        val r = radiusM ?: return
        scope.launch {
            busy = true
            message = null
            val here = context.preciseLocation()
            busy = false
            when {
                here == null -> message = "No location found. Check that location is on and allowed, then try again."
                here.accuracy > MAX_HOME_ERROR_M ->
                    message = "The location is only accurate to ${here.accuracy.roundToInt()} m. Move near a window and try again."
                else -> save(HomeSpot(here.latitude, here.longitude, r))
            }
        }
    }

    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        if (context.hasFineLocation()) useCurrent() else message = "Precise location is needed to set your home."
    }

    Page("Home location", onBack) {
        val pending = state.pending.filter { it.change.setting == Setting.HOME_LOCATION }
        if (pending.isNotEmpty()) item {
            PendingPanel(state, pending, { it }) { context.repository.cancel(it); message = null }
        }
        item {
            Note(
                if (saved == null) "Stand at home, then save where you are. This first save applies right away; later changes take 24 hours."
                else "Home is set with a ${saved.radiusM} m radius. Changing the place or the radius takes 24 hours.",
            )
        }
        item { NumberRow("Radius (50 to 2000)", "m", radius, radiusM != null) { radius = it } }
        if (saved != null) item {
            Button(
                { save(saved.copy(radiusM = radiusM!!)) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
                enabled = radiusM != null && radiusM != saved.radiusM,
            ) { Text("Change radius only") }
        }
        item {
            Button(
                { if (context.hasFineLocation()) useCurrent() else ask.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)) },
                Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = radiusM != null && !busy,
            ) { Text(if (busy) "Finding you" else "Use where I am now") }
        }
        message?.let { item { Text(it) } }
        item { Note("The location stays on this phone.") }
    }
}

@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val events by remember { context.repository.history() }.collectAsStateWithLifecycle(null)
    val labels = remember { HashMap<String, String>() }

    Page("History", onBack) {
        val list = events ?: return@Page
        if (list.isEmpty()) item { Note("Nothing yet. Each time a gate appears, what you did next is listed here.") }
        items(list, key = { it.id }) { event ->
            val label = labels.getOrPut(event.pkg) { context.appLabel(event.pkg) }
            val what = when (event.outcome) {
                Outcome.LEFT -> "Left at the gate"
                Outcome.WAITED -> "Waited, then opened"
                Outcome.PASS -> "Used a pass"
                Outcome.PEEK -> "Peeked"
            }
            val where = when (event.place) {
                Place.HOME -> ", at home"
                Place.ELSEWHERE -> ", elsewhere"
                null -> ""
            }
            val time = DateUtils.formatDateTime(
                context, event.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL,
            )
            AppRowStatic(event.pkg, label, "$what$where\n$time")
        }
    }
}
