package app.doorstop.data

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import androidx.room.Room
import app.doorstop.core.AppRule
import app.doorstop.core.Change
import app.doorstop.core.Decision
import app.doorstop.core.GateState
import app.doorstop.core.Now
import app.doorstop.core.PassGroup
import app.doorstop.core.PassUse
import app.doorstop.core.Place
import app.doorstop.core.PlaceFix
import app.doorstop.core.RulesEngine
import app.doorstop.core.RulesEngine.MINUTE
import app.doorstop.core.Unlock
import app.doorstop.core.UnlockType
import app.doorstop.core.Wait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Holds the state in memory and writes changes to Room. Call from the main thread.
 * The database is read once per process.
 */
class GateRepository(private val context: Context) {
    private val dao = Room.databaseBuilder(context, GateDatabase::class.java, "gate.db")
        .addMigrations(GateDatabase.ONLY_AT_HOME).build().dao()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val writes = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private val _state = MutableStateFlow(GateState())
    val state: StateFlow<GateState> = _state

    /** Boot count cannot change while this process lives. */
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** Apps let through because the current place has no limit. Not saved, since it is only a short allowance. */
    private val noLimitUntil = HashMap<String, Long>()

    /** Latest location result, kept so a second gate within five minutes needs no new request. */
    var lastFix: PlaceFix? = null

    var loaded = false
        private set

    private val loading = scope.async {
        val unlocks = dao.unlocks(boot)
        _state.value = GateState(
            apps = dao.apps().associateBy { it.pkg },
            groups = dao.groups().associateBy { it.id },
            uses = dao.uses(),
            waits = dao.waits(boot).associateBy { it.pkg },
            unlocks = unlocks.filterNot { it.isPeek }.associateBy { it.pkg },
            peeks = unlocks.filter { it.isPeek }.associateBy { it.pkg },
            pending = dao.pending(),
            home = dao.home(),
        )
        loaded = true
        applyDueChanges()
        write { dao.trimHistory() }
    }

    init {
        // One writer keeps saves in the order they happened.
        scope.launch(Dispatchers.IO) { for (job in writes) job() }
    }

    suspend fun load() = loading.await()

    private fun write(job: suspend () -> Unit) {
        writes.trySend(job)
    }

    fun now() = Now(SystemClock.elapsedRealtime(), boot, System.currentTimeMillis(), LocalDate.now())

    // ---- Gate ----

    fun isOpen(pkg: String): Boolean {
        applyDueChanges()
        val now = now()
        return RulesEngine.isOpen(state.value, pkg, now) || now.elapsed < (noLimitUntil[pkg] ?: 0)
    }

    fun decide(pkg: String): Decision {
        if (isOpen(pkg)) return Decision.Open
        val now = now()
        val decision = RulesEngine.decide(state.value, pkg, lastFix, now)
        if (decision == Decision.NoLimitHere) noLimitUntil[pkg] = now.elapsed + NO_LIMIT_ALLOWANCE
        return decision
    }

    fun startWait(pkg: String) {
        val wait = Wait(pkg, SystemClock.elapsedRealtime(), boot)
        _state.value = state.value.copy(waits = state.value.waits + (pkg to wait))
        write { dao.put(wait) }
    }

    fun unlock(pkg: String, type: UnlockType, place: Place?) {
        val s = state.value
        val app = s.apps[pkg] ?: return
        val now = now()
        val use = if (type == UnlockType.PASS) {
            if (RulesEngine.passesLeft(s, app.passGroup, now.date) == 0) return
            PassUse(app.passGroup, pkg, RulesEngine.passUseDay(s, app.passGroup, now.date))
        } else null
        val length = when (type) {
            UnlockType.WAIT -> app.unlockMin * MINUTE
            UnlockType.PASS -> app.passMin * MINUTE
            UnlockType.PEEK -> RulesEngine.PEEK_LENGTH
        }
        val unlock = Unlock(pkg, type == UnlockType.PEEK, type, now.elapsed, now.elapsed + length, boot)
        _state.value = s.copy(
            uses = if (use != null) s.uses + use else s.uses,
            waits = if (type == UnlockType.WAIT) s.waits - pkg else s.waits,
            unlocks = if (unlock.isPeek) s.unlocks else s.unlocks + (pkg to unlock),
            peeks = if (unlock.isPeek) s.peeks + (pkg to unlock) else s.peeks,
        )
        val outcome = when (type) {
            UnlockType.WAIT -> Outcome.WAITED
            UnlockType.PASS -> Outcome.PASS
            UnlockType.PEEK -> Outcome.PEEK
        }
        write {
            if (type == UnlockType.WAIT) dao.endWait(pkg)
            dao.unlock(unlock, use, GateEvent(pkg, place, outcome, now.wall))
        }
    }

    fun logLeft(pkg: String, place: Place?) {
        val event = GateEvent(pkg, place, Outcome.LEFT, System.currentTimeMillis())
        write { dao.add(event) }
    }

    fun history() = dao.history()

    // ---- Rules ----

    fun addApp(app: AppRule, group: PassGroup) = updateRules { RulesEngine.addApp(it, app, group) }

    fun submit(changes: List<Change>) = updateRules { start ->
        val now = now()
        changes.fold(start) { s, change -> RulesEngine.submit(s, change, now) }
    }

    fun cancel(change: Change) = updateRules { RulesEngine.cancel(it, change) }

    fun applyDueChanges() {
        if (state.value.pending.isNotEmpty()) updateRules { RulesEngine.applyDue(it, now()) }
    }

    private fun updateRules(block: (GateState) -> GateState) {
        val old = state.value
        val new = block(old)
        if (new == old) return
        if (new.home != old.home) lastFix = null
        noLimitUntil.clear() // New rules count from the next time an app opens.
        _state.value = new
        write { dao.saveRules(new) }
    }

    private companion object {
        const val NO_LIMIT_ALLOWANCE = 15 * MINUTE
    }
}
