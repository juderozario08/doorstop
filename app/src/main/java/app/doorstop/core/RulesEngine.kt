package app.doorstop.core

import app.doorstop.core.Decision.Status
import java.time.LocalDate
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** All gate decisions. No Android code, no clock access and no side effects. */
object RulesEngine {
    const val MINUTE = 60_000L
    const val LOCATION_REUSE = 5 * MINUTE
    const val CHANGE_DELAY = 24 * 60 * MINUTE
    const val READY_WINDOW = 10 * MINUTE
    const val PEEK_WINDOW = 90 * MINUTE
    const val PEEK_LENGTH = 2 * MINUTE
    private const val MAX_MARGIN_M = 300.0

    // ---- Opening an app ----

    /** Cheap check for the service: can this app stay on screen without the gate? */
    fun isOpen(state: GateState, pkg: String, now: Now): Boolean {
        val app = state.apps[pkg] ?: return true
        if (app.home.rule == Rule.NO_LIMIT && app.elsewhere.rule == Rule.NO_LIMIT) return true
        return state.unlocks[pkg].isActive(now) || state.peeks[pkg].isActive(now)
    }

    fun decide(state: GateState, pkg: String, fix: PlaceFix?, now: Now): Decision {
        if (isOpen(state, pkg, now)) return Decision.Open
        val app = state.apps.getValue(pkg)
        if (app.needsPlace && fix == null) return Decision.NeedPlace(notBefore = now.elapsed - MINUTE)

        val place = if (app.needsPlace) fix!!.place else null
        val rule = if (place == Place.ELSEWHERE) app.elsewhere else app.home

        fun gate(status: Status, until: Long = 0) = Decision.Gate(
            status, place, until, passesLeft(state, app.passGroup, now.date), peekUntil(state, app, now),
        )

        return when (rule.rule) {
            Rule.NO_LIMIT -> Decision.NoLimitHere
            Rule.BLOCKED -> gate(Status.BLOCKED)
            Rule.WAIT -> {
                val wait = state.waits[pkg]?.takeIf { it.boot == now.boot } ?: return gate(Status.START_WAIT)
                val readyAt = wait.startedAt + rule.waitMin * MINUTE
                when {
                    now.elapsed < readyAt -> gate(Status.WAITING, readyAt)
                    now.elapsed >= readyAt + READY_WINDOW -> gate(Status.START_WAIT)
                    // A finished wait only counts for the place you are in now, not where it began.
                    place != null && fix!!.takenAt < readyAt -> Decision.NeedPlace(notBefore = readyAt)
                    else -> gate(Status.READY, readyAt + READY_WINDOW)
                }
            }
        }
    }

    fun Unlock?.isActive(now: Now) = this != null && boot == now.boot && now.elapsed < endsAt

    /** End of the tracking peek window, or null when peeking is not available. */
    private fun peekUntil(state: GateState, app: AppRule, now: Now): Long? {
        if (!app.peeks) return null
        val last = state.unlocks[app.pkg]?.takeIf { it.boot == now.boot } ?: return null
        return (last.endsAt + PEEK_WINDOW).takeIf { now.elapsed < it }
    }

    // ---- Passes ----

    /** Passes count against the latest date seen, so moving the clock back never brings any back. */
    private fun passDate(state: GateState, group: String, today: LocalDate): LocalDate {
        val lastUse = state.uses.filter { it.passGroup == group }.maxOfOrNull { it.day } ?: return today
        return maxOf(today, LocalDate.ofEpochDay(lastUse))
    }

    fun passesLeft(state: GateState, groupId: String, today: LocalDate): Int {
        val group = state.groups[groupId] ?: return 0
        val date = passDate(state, groupId, today)
        val from = if (group.period == Period.DAY) date else date.withDayOfMonth(1)
        val used = state.uses.count { it.passGroup == groupId && it.day >= from.toEpochDay() }
        return (group.max - used).coerceAtLeast(0)
    }

    /** The day a use is recorded under. */
    fun passUseDay(state: GateState, groupId: String, today: LocalDate): Long =
        passDate(state, groupId, today).toEpochDay()

    // ---- Location ----

    /** A vague fix gets some benefit of the doubt towards home, but never enough to reach across town. */
    fun placeOf(home: HomeSpot, lat: Double, lng: Double, accuracyM: Float): Place {
        val margin = if (accuracyM > home.radiusM) minOf(accuracyM.toDouble(), MAX_MARGIN_M) else 0.0
        return if (distanceM(home.lat, home.lng, lat, lng) <= home.radiusM + margin) Place.HOME else Place.ELSEWHERE
    }

    private fun distanceM(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }

    // ---- Changing the rules ----

    /** True when the change makes things easier and so has to wait 24 hours. */
    fun isLooser(state: GateState, change: Change): Boolean {
        val app = state.apps[change.target]
        return when (change.setting) {
            Setting.HOME_RULE -> app != null && decodeRule(change.value).strictness < app.home.strictness
            Setting.ELSEWHERE_RULE -> app != null && decodeRule(change.value).strictness < app.elsewhere.strictness
            Setting.UNLOCK_LENGTH -> app != null && change.value.toInt() > app.unlockMin
            Setting.PASS_LENGTH -> app != null && change.value.toInt() > app.passMin
            Setting.PEEKS -> app != null && change.value.toBoolean() && !app.peeks
            Setting.GROUP_PASSES -> {
                val old = state.groups[change.target]
                val new = decodeGroup(change.target, change.value)
                old != null && (perDay(new) > perDay(old) || perMonth(new) > perMonth(old))
            }
            // Another group can hold unused passes, so switching counts as getting more.
            Setting.PASS_GROUP -> true
            Setting.REMOVE_APP -> true
            Setting.HOME_LOCATION -> state.home != null
        }
    }

    private fun perDay(g: PassGroup) = g.max
    private fun perMonth(g: PassGroup) = if (g.period == Period.DAY) g.max * 31 else g.max

    fun apply(state: GateState, change: Change): GateState {
        fun edit(block: AppRule.() -> AppRule): GateState {
            val app = state.apps[change.target] ?: return state
            return state.copy(apps = state.apps + (app.pkg to app.block()))
        }
        return when (change.setting) {
            Setting.HOME_RULE -> edit { copy(home = decodeRule(change.value)) }
            Setting.ELSEWHERE_RULE -> edit { copy(elsewhere = decodeRule(change.value)) }
            Setting.UNLOCK_LENGTH -> edit { copy(unlockMin = change.value.toInt()) }
            Setting.PASS_LENGTH -> edit { copy(passMin = change.value.toInt()) }
            Setting.PEEKS -> edit { copy(peeks = change.value.toBoolean()) }
            Setting.GROUP_PASSES ->
                state.copy(groups = state.groups + (change.target to decodeGroup(change.target, change.value)))
            Setting.PASS_GROUP -> {
                val (passes, id) = change.value.split('|', limit = 2)
                edit { copy(passGroup = id) }.withGroup(decodeGroup(id, passes)).withoutUnusedGroups()
            }
            Setting.REMOVE_APP -> state.copy(
                apps = state.apps - change.target,
                waits = state.waits - change.target,
                unlocks = state.unlocks - change.target,
                peeks = state.peeks - change.target,
                pending = state.pending.filterNot { it.change.target == change.target },
            ).withoutUnusedGroups()
            Setting.HOME_LOCATION -> state.copy(home = decodeHome(change.value))
        }
    }

    fun addApp(state: GateState, app: AppRule, group: PassGroup): GateState =
        if (app.pkg in state.apps) state
        else state.copy(apps = state.apps + (app.pkg to app)).withGroup(group)

    /** Tightening happens now. Loosening is queued. A newer edit replaces a queued one. */
    fun submit(state: GateState, change: Change, now: Now): GateState {
        val cleared = cancel(state, change)
        if (!isLooser(state, change)) return apply(cleared, change)
        return cleared.copy(
            pending = cleared.pending + PendingChange(change, now.wall + CHANGE_DELAY, now.elapsed, now.boot),
        )
    }

    fun cancel(state: GateState, change: Change) = state.copy(
        pending = state.pending.filterNot { it.change.setting == change.setting && it.change.target == change.target },
    )

    fun applyDue(state: GateState, now: Now): GateState {
        val due = state.pending.filter { timeLeft(it, now) <= 0 }
        return due.sortedBy { it.effectiveAt }.fold(state) { s, p -> apply(cancel(s, p.change), p.change) }
    }

    /** Within one boot the uptime clock must agree too, so moving the date forward does not skip the delay. */
    fun timeLeft(p: PendingChange, now: Now): Long {
        val byDate = p.effectiveAt - now.wall
        val byUptime = if (p.boot == now.boot) p.requestedElapsed + CHANGE_DELAY - now.elapsed else 0
        return maxOf(byDate, byUptime)
    }

    /** Joining a shared group that exists keeps its limit, so one app cannot change it for the others. */
    private fun GateState.withGroup(group: PassGroup) =
        if (!group.isOwn && group.id in groups) this else copy(groups = groups + (group.id to group))

    private fun GateState.withoutUnusedGroups(): GateState {
        val used = apps.values.mapTo(HashSet()) { it.passGroup }
        return copy(
            groups = groups.filterKeys { it in used },
            pending = pending.filterNot { it.change.setting == Setting.GROUP_PASSES && it.change.target !in used },
        )
    }

    // ---- Stored values ----

    fun encode(rule: PlaceRule) = "${rule.rule},${rule.waitMin}"
    fun decodeRule(value: String) = value.split(',').let { PlaceRule(Rule.valueOf(it[0]), it[1].toInt()) }
    fun encode(group: PassGroup) = "${group.max},${group.period}"
    fun encodeWithId(group: PassGroup) = "${encode(group)}|${group.id}"
    fun decodeGroup(id: String, value: String) =
        value.split(',').let { PassGroup(id, it[0].toInt(), Period.valueOf(it[1])) }
    fun encode(home: HomeSpot) = "${home.lat},${home.lng},${home.radiusM}"
    fun decodeHome(value: String) =
        value.split(',').let { HomeSpot(it[0].toDouble(), it[1].toDouble(), it[2].toInt()) }
}
