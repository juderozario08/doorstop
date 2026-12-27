package app.doorstop.ui

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.doorstop.core.GateState
import app.doorstop.data.hasFineLocation
import app.doorstop.repository

private data class Setup(val service: Boolean, val location: Boolean, val battery: Boolean)

private fun Context.readSetup() = Setup(
    service = getSystemService(AccessibilityManager::class.java)
        .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        .any { it.resolveInfo.serviceInfo.packageName == packageName },
    location = hasFineLocation(),
    battery = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
)

private fun Context.openAppInfo() =
    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

@Composable
fun MainScreen(state: GateState, onAdd: () -> Unit, onEdit: (String) -> Unit, onHome: () -> Unit, onHistory: () -> Unit) {
    val context = LocalContext.current
    var setup by remember { mutableStateOf(context.readSetup()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { setup = context.readSetup() }
    val askLocation = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        setup = context.readSetup()
        // Android stops showing the dialog after two refusals, so fall back to the app info page.
        if (!setup.location) context.openAppInfo()
    }
    val apps = remember(state.apps) { state.apps.values.map { it to context.appLabel(it.pkg) }.sortedBy { it.second.lowercase() } }

    Page("Doorstop") {
        if (!setup.service) item {
            Step(
                "Turn on the gate",
                "Choose Doorstop under Accessibility and turn it on. If Android says the setting is restricted, open App info, " +
                    "then the menu in the corner, and choose Allow restricted settings.",
                "Open Accessibility", { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                "App info", { context.openAppInfo() },
            )
        }
        if (!setup.location) item {
            Step(
                "Allow precise location",
                "Used only while a gate is on screen, to tell home from elsewhere. Without it, home rules apply everywhere.",
                "Allow location", { askLocation.launch(arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)) },
            )
        }
        if (state.home == null) item {
            Step("Set your home", "Until you do, nowhere counts as home, so apps gated only at home stay open.", "Set home", onHome)
        }
        if (!setup.battery) item {
            Step(
                "Keep the gate running",
                "Set battery usage to Unrestricted so Android does not shut Doorstop down in the background.",
                "App info", { context.openAppInfo() },
            )
        }
        if (state.pending.isNotEmpty()) {
            item { Section("Waiting to take effect") }
            item { PendingPanel(state, state.pending, context::appLabel, context.repository::cancel) }
        }
        item { Section("Gated apps") }
        if (apps.isEmpty()) item { Note("No apps yet. Add any app that you open more often than you want to.") }
        items(apps, key = { it.first.pkg }) { (app, label) ->
            AppRow(app.pkg, label, "Home: ${app.home.text()}\nElsewhere: ${app.elsewhere.text()}") { onEdit(app.pkg) }
        }
        item { Button(onAdd, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Add an app") } }
        item { Section("More") }
        item { OutlinedButton(onHome, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Home location") } }
        item { OutlinedButton(onHistory, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("History") } }
    }
}

@Composable
private fun Step(
    title: String, text: String, action: String, onAction: () -> Unit,
    second: String? = null, onSecond: () -> Unit = {},
) = Panel(highlight = true) {
    Text(title, style = MaterialTheme.typography.titleMedium)
    Text(text, style = MaterialTheme.typography.bodyMedium)
    Button(onAction, Modifier.fillMaxWidth()) { Text(action) }
    second?.let { OutlinedButton(onSecond, Modifier.fillMaxWidth()) { Text(it) } }
}
