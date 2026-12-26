package app.doorstop

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import app.doorstop.core.RulesEngine.isActive
import app.doorstop.core.Unlock
import app.doorstop.ui.GateActivity
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Sleeps until a gated app comes on screen. Android filters out every other app before waking it. */
class GateAccessibilityService : AccessibilityService() {
    private val scope = MainScope()
    private val handler = Handler(Looper.getMainLooper())
    private val recheck = Runnable { recheck() }
    private var listening = false
    private var retries = 0

    /** The app whose unlock ends next. */
    private var ending: String? = null

    override fun onServiceConnected() {
        scope.launch {
            repository.load()
            rootInActiveWindow?.packageName?.let { gateIfNeeded(it.toString()) }
            launch {
                repository.state.map { it.apps.keys }.distinctUntilChanged().collect { configure() }
            }
            launch {
                repository.state.map { it.unlocks to it.peeks }.distinctUntilChanged().collect { schedule() }
            }
        }
    }

    /**
     * The window list is needed only to see whether an app is still open when its unlock ends,
     * so Android is asked to maintain it only while an unlock is running.
     */
    private fun configure() {
        serviceInfo = serviceInfo?.apply {
            // An empty filter would mean every app, so fall back to our own package.
            packageNames = repository.state.value.apps.keys.ifEmpty { setOf(packageName) }.toTypedArray()
            val windows = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            flags = if (listening) flags or windows else flags and windows.inv()
        } ?: return
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Only the package name is used. Events that beat the first load are covered when the service connects.
        if (repository.loaded) event.packageName?.let { gateIfNeeded(it.toString()) }
    }

    override fun onInterrupt() = Unit

    private fun gateIfNeeded(pkg: String) {
        if (!repository.isOpen(pkg)) startActivity(GateActivity.intent(this, pkg))
    }

    /** Apps on screen, including both halves of a split screen. Only package names are read. */
    private fun visiblePackages(): List<String> = windows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .mapNotNull { it.root?.packageName?.toString() }

    // ---- Unlock expiry ----

    private fun nextExpiry(): Unlock? {
        val now = repository.now()
        val state = repository.state.value
        return (state.unlocks.values + state.peeks.values).filter { it.isActive(now) }.minByOrNull { it.endsAt }
    }

    private fun schedule() {
        handler.removeCallbacks(recheck)
        val next = nextExpiry()
        ending = next?.pkg
        if (next == null) return
        handler.postDelayed(recheck, next.endsAt - repository.now().elapsed + 100)
        listen(true)
    }

    private fun recheck() {
        handler.removeCallbacks(recheck)
        val awake = getSystemService(PowerManager::class.java).isInteractive &&
            !getSystemService(KeyguardManager::class.java).isKeyguardLocked
        if (awake) {
            val visible = visiblePackages()
            val ended = ending?.takeIf { !repository.isOpen(it) }
            // The notification shade can hide every app at the moment time runs out. Look again shortly.
            if (ended != null && visible.isEmpty() && retries < MAX_RETRIES) {
                retries++
                handler.postDelayed(recheck, 2_000)
                return
            }
            retries = 0
            visible.ifEmpty { listOfNotNull(ended) }.forEach { gateIfNeeded(it) }
        }
        schedule()
        // With the screen off, keep listening so the check happens as soon as the phone is unlocked.
        if (awake && nextExpiry() == null) listen(false)
    }

    /** The delayed check pauses while the phone sleeps, so it is repeated when the screen comes back. */
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            retries = 0
            recheck()
        }
    }

    private fun listen(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_USER_PRESENT).apply { addAction(Intent.ACTION_SCREEN_ON) })
        } else {
            unregisterReceiver(screenReceiver)
        }
        configure()
    }

    override fun onDestroy() {
        handler.removeCallbacks(recheck)
        if (listening) unregisterReceiver(screenReceiver)
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val MAX_RETRIES = 60
    }
}
