package app.doorstop.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.addCallback
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.doorstop.core.AppRule
import app.doorstop.core.Decision
import app.doorstop.core.Decision.Status
import app.doorstop.core.Place
import app.doorstop.core.RulesEngine
import app.doorstop.core.RulesEngine.MINUTE
import app.doorstop.core.UnlockType
import app.doorstop.data.findPlace
import app.doorstop.data.hasFineLocation
import app.doorstop.data.isLocationOn
import app.doorstop.repository
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Stands in front of a gated app. Does work only while it is visible. */
class GateActivity : ComponentActivity() {
    private var pkg by mutableStateOf("")
    private var view by mutableStateOf<GateView?>(null)

    /** Wakes the loop early, for example after a tap. */
    private val refresh = Channel<Unit>(Channel.CONFLATED)
    private var opened = false
    private var leftLogged = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bars, bars)
        show(intent)
        onBackPressedDispatcher.addCallback(this) { goHome() }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { run() }
        }
        setContent {
            DoorstopTheme(gate = true) {
                val label = remember(pkg) { appLabel(pkg) }
                GateScreen(pkg, label, view, ::open, { unlock(UnlockType.PASS) }, { unlock(UnlockType.PEEK) }, ::retryPlace, ::fix, ::goHome)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        show(intent)
        refresh.trySend(Unit)
    }

    private fun show(intent: Intent) {
        val next = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        if (next != pkg) view = null
        pkg = next
        opened = false
        leftLogged = false
    }

    private suspend fun run() {
        repository.load()
        // "Home" is checked again every time, so the gate lifts as soon as you have left.
        if (repository.lastFix?.place == Place.HOME) repository.lastFix = null
        dropOldFix()
        while (true) {
            val now = SystemClock.elapsedRealtime()
            when (val decision = repository.decide(pkg)) {
                Decision.Open, Decision.NoLimitHere -> {
                    opened = true
                    finish()
                    return
                }
                is Decision.NeedPlace -> {
                    view = null
                    repository.lastFix = findPlace(repository.state.value.home, decision.notBefore)
                }
                is Decision.Gate -> {
                    if (decision.status == Status.START_WAIT) {
                        repository.startWait(pkg)
                        continue
                    }
                    val app = repository.state.value.apps[pkg] ?: continue
                    view = GateView(decision, app, now, problem = if (decision.place != null && repository.lastFix?.assumed == true) placeProblem() else null)
                    withTimeoutOrNull(sleepFor(decision, now)) { refresh.receive() }
                }
            }
        }
    }

    /** Ticks each second only during a countdown. Otherwise sleeps until something on screen changes. */
    private fun sleepFor(gate: Decision.Gate, now: Long): Long {
        if (gate.status == Status.WAITING) return (gate.until - now - 1) % 1000 + 1
        val next = listOfNotNull(gate.until.takeIf { gate.status == Status.READY }, gate.peekUntil).minOrNull()
        return if (next == null) Long.MAX_VALUE else next - now + 1
    }

    private fun dropOldFix() {
        val fix = repository.lastFix ?: return
        if (fix.assumed || SystemClock.elapsedRealtime() - fix.takenAt > RulesEngine.LOCATION_REUSE) repository.lastFix = null
    }

    private fun placeProblem() = when {
        !hasFineLocation() -> PlaceProblem.NOT_ALLOWED
        !isLocationOn() -> PlaceProblem.TURNED_OFF
        else -> PlaceProblem.NOT_FOUND
    }

    /** Coming back to the gate checks the place again. */
    private fun fix(problem: PlaceProblem) = when (problem) {
        PlaceProblem.NOT_ALLOWED -> startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        PlaceProblem.TURNED_OFF -> startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
        PlaceProblem.NOT_FOUND -> Unit
    }

    private fun retryPlace() {
        repository.lastFix = null
        view = null
        refresh.trySend(Unit)
    }

    private fun open() {
        dropOldFix() // If the last location is stale, the place is checked once more before opening.
        unlock(UnlockType.WAIT)
    }

    private fun unlock(type: UnlockType) {
        val gate = repository.decide(pkg) as? Decision.Gate
        val allowed = gate != null && when (type) {
            UnlockType.WAIT -> gate.status == Status.READY
            UnlockType.PASS -> gate.passesLeft > 0
            UnlockType.PEEK -> gate.peekUntil != null
        }
        if (allowed) repository.unlock(pkg, type, gate.place)
        refresh.trySend(Unit) // The loop closes the gate if the app is now open.
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onStop() {
        super.onStop()
        if (!opened && !leftLogged && !isChangingConfigurations) {
            leftLogged = true
            repository.logLeft(pkg, view?.gate?.place)
        }
    }

    companion object {
        private const val EXTRA_PACKAGE = "package"

        fun intent(context: Context, pkg: String): Intent = Intent(context, GateActivity::class.java)
            .putExtra(EXTRA_PACKAGE, pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
    }
}

private data class GateView(
    val gate: Decision.Gate,
    val app: AppRule,
    val now: Long,
    val problem: PlaceProblem?,
)

/** Why the phone's place is unknown, and what fixes it. */
private enum class PlaceProblem(val text: String, val action: String?) {
    NOT_ALLOWED("Doorstop is not allowed to use precise location.", "Allow location"),
    TURNED_OFF("Location is turned off on this phone.", "Turn on location"),
    NOT_FOUND("Your location could not be found.", null),
}

@Composable
private fun GateScreen(
    pkg: String,
    label: String,
    view: GateView?,
    onOpen: () -> Unit,
    onPass: () -> Unit,
    onPeek: () -> Unit,
    onRetry: () -> Unit,
    onFix: (PlaceProblem) -> Unit,
    onLeave: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val gate = view?.gate
    Column(
        Modifier.fillMaxSize().background(colors.background).safeDrawingPadding().padding(24.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(pkg, 36.dp)
            Spacer(Modifier.width(12.dp))
            Text(label, color = colors.onBackground, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(40.dp))
        if (gate == null) {
            Text("Checking where you are", color = colors.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.weight(1f))
        } else {
            val where = when (gate.place) {
                Place.HOME -> " at home"
                Place.ELSEWHERE -> " away from home"
                null -> ""
            }
            val lead = when (gate.place) {
                Place.HOME -> "At home, so the wait is ${view.app.home.waitMin} min. "
                Place.ELSEWHERE -> "Away from home, so the wait is ${view.app.elsewhere.waitMin} min. "
                null -> ""
            }
            val (headline, detail) = when (gate.status) {
                Status.BLOCKED -> "Blocked" to "$label is blocked$where."
                Status.READY -> "Ready" to "Open it within 10 minutes of the wait ending, or the wait starts over."
                else -> clock(gate.until - view.now) to "${lead}You can leave this screen and the wait keeps running."
            }
            Text(
                headline, color = colors.onBackground, fontSize = 72.sp, lineHeight = 76.sp,
                fontWeight = FontWeight.Medium, letterSpacing = (-2).sp,
                style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                detail, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
            )
            view.problem?.let { problem ->
                Spacer(Modifier.height(12.dp))
                Text("${problem.text} Home rules apply for now.", color = Amber, style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onRetry) { Text("Check again") }
                    problem.action?.let { TextButton({ onFix(problem) }) { Text(it) } }
                }
            }
            val wait = (if (gate.place == Place.ELSEWHERE) view.app.elsewhere else view.app.home).waitMin * MINUTE
            Wedge(
                fraction = when (gate.status) {
                    Status.BLOCKED -> 1f
                    Status.READY -> 0f
                    else -> ((gate.until - view.now).toFloat() / wait).coerceIn(0f, 1f)
                },
                Modifier.weight(1f).fillMaxWidth().padding(vertical = 24.dp),
            )
            Actions(gate, view.app, label, onOpen, onPass, onPeek)
        }
        TextButton(onLeave, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Leave") }
    }
}

@Composable
private fun Actions(
    gate: Decision.Gate, app: AppRule, label: String,
    onOpen: () -> Unit, onPass: () -> Unit, onPeek: () -> Unit,
) {
    var confirming by remember(app.pkg) { mutableStateOf(false) }
    val button = Modifier.fillMaxWidth().heightIn(min = 52.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (gate.status == Status.READY) {
            Button(onOpen, button) { Text("Open $label for ${app.unlockMin} min") }
        }
        if (gate.peekUntil != null) {
            OutlinedButton(onPeek, button) { Text("Peek for ${RulesEngine.PEEK_LENGTH / MINUTE} min to track an order") }
        }
        when {
            gate.passesLeft == 0 -> Text(
                "No passes left", Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
            confirming -> Button(onPass, button) { Text("Use 1 of ${gate.passesLeft} left and open now") }
            else -> OutlinedButton({ confirming = true }, button) {
                Text("Use a pass for ${app.passMin} min (${gate.passesLeft} left)")
            }
        }
    }
}

/** The doorstop itself. It shrinks as the wait runs down, redrawn once a second with no animation. */
@Composable
private fun Wedge(fraction: Float, modifier: Modifier) {
    Canvas(modifier) {
        fun wedge(f: Float) = Path().apply {
            moveTo(0f, size.height)
            lineTo(size.width, size.height)
            lineTo(0f, size.height - size.height * f)
            close()
        }
        drawPath(wedge(1f), Color(0xFF161B19))
        if (fraction > 0f) drawPath(wedge(fraction), Amber)
    }
}
