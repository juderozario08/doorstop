package app.doorstop.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledApp(val pkg: String, val label: String)

fun Context.appLabel(pkg: String): String = try {
    packageManager.getApplicationInfo(pkg, 0).loadLabel(packageManager).toString()
} catch (_: Exception) {
    pkg
}

/** Launchable apps, minus the ones that would lock you out of the phone itself. */
suspend fun Context.installedApps(): List<InstalledApp> = withContext(Dispatchers.Default) {
    fun packagesFor(intent: Intent) = packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }
    val skip = buildSet {
        add(packageName)
        addAll(packagesFor(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)))
        packageManager.resolveActivity(Intent(Intent.ACTION_DIAL), 0)?.let { add(it.activityInfo.packageName) }
        packageManager.resolveActivity(Intent(Settings.ACTION_SETTINGS), 0)?.let { add(it.activityInfo.packageName) }
    }
    packagesFor(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
        .distinct()
        .filterNot { it in skip }
        .map { InstalledApp(it, appLabel(it)) }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun AppIcon(pkg: String, size: Dp = 40.dp) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.packageManager.getApplicationIcon(pkg).toBitmap(144, 144).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(size)) { icon?.let { Image(it, contentDescription = null, Modifier.size(size)) } }
}
