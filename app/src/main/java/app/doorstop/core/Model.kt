package app.doorstop.core

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDate

// Plain data. The Room annotations are ordinary JVM annotations, so nothing here needs Android.

enum class Rule { NO_LIMIT, WAIT, BLOCKED }
enum class Place { HOME, ELSEWHERE }
enum class Period { DAY, MONTH }
enum class UnlockType { WAIT, PASS, PEEK }

data class PlaceRule(val rule: Rule, val waitMin: Int) {
    /** Longer waits are stricter, and blocked is stricter than any wait. */
    val strictness: Int
        get() = when (rule) {
            Rule.NO_LIMIT -> 0
            Rule.WAIT -> waitMin
            Rule.BLOCKED -> Int.MAX_VALUE
        }
}

@Entity(tableName = "app_rules")
data class AppRule(
    @PrimaryKey val pkg: String,
    @Embedded(prefix = "home_") val home: PlaceRule,
    @Embedded(prefix = "elsewhere_") val elsewhere: PlaceRule,
    val unlockMin: Int,
    val passMin: Int,
    val passGroup: String,
    val peeks: Boolean,
) {
    val needsPlace get() = home.strictness != elsewhere.strictness
}

@Entity(tableName = "pass_groups")
data class PassGroup(@PrimaryKey val id: String, val max: Int, val period: Period) {
    val isOwn get() = id.startsWith(OWN)

    companion object {
        private const val OWN = "app:"
        fun ownId(pkg: String) = OWN + pkg
    }
}

/** The day is a calendar date (epoch day), because passes reset by calendar. */
@Entity(tableName = "pass_uses")
data class PassUse(
    val passGroup: String,
    val pkg: String,
    val day: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

/** Times are `elapsedRealtime()` values, valid only while [boot] matches the current boot count. */
@Entity(tableName = "waits")
data class Wait(@PrimaryKey val pkg: String, val startedAt: Long, val boot: Int)

@Entity(tableName = "unlocks", primaryKeys = ["pkg", "isPeek"])
data class Unlock(
    val pkg: String,
    val isPeek: Boolean,
    val type: UnlockType,
    val startedAt: Long,
    val endsAt: Long,
    val boot: Int,
)

@Entity(tableName = "home")
data class HomeSpot(val lat: Double, val lng: Double, val radiusM: Int, @PrimaryKey val id: Int = 0)

enum class Setting { HOME_RULE, ELSEWHERE_RULE, UNLOCK_LENGTH, PASS_LENGTH, PASS_GROUP, PEEKS, REMOVE_APP, GROUP_PASSES, HOME_LOCATION }

/** One edited setting. [target] is a package, a pass group id, or empty for the home location. */
data class Change(val setting: Setting, val target: String, val value: String = "")

@Entity(tableName = "pending_changes", primaryKeys = ["setting", "target"])
data class PendingChange(
    @Embedded val change: Change,
    val effectiveAt: Long,
    val requestedElapsed: Long,
    val boot: Int,
)

/** Everything the rules need, held in memory. */
data class GateState(
    val apps: Map<String, AppRule> = emptyMap(),
    val groups: Map<String, PassGroup> = emptyMap(),
    val uses: List<PassUse> = emptyList(),
    val waits: Map<String, Wait> = emptyMap(),
    val unlocks: Map<String, Unlock> = emptyMap(),
    val peeks: Map<String, Unlock> = emptyMap(),
    val pending: List<PendingChange> = emptyList(),
    val home: HomeSpot? = null,
)

data class Now(val elapsed: Long, val boot: Int, val wall: Long, val date: LocalDate)

/** Where the phone is. [assumed] means no usable location arrived, so home is presumed. */
data class PlaceFix(val place: Place, val takenAt: Long, val assumed: Boolean = false)

sealed interface Decision {
    /** Not gated, or an unlock is running. */
    data object Open : Decision

    /** The rule for this place has no limit. */
    data object NoLimitHere : Decision

    /** A location taken at or after [notBefore] is needed first. */
    data class NeedPlace(val notBefore: Long) : Decision

    /** Show the gate. [until] is when a wait finishes (WAITING) or expires (READY). */
    data class Gate(
        val status: Status,
        val place: Place?,
        val until: Long,
        val passesLeft: Int,
        val peekUntil: Long?,
    ) : Decision

    enum class Status { BLOCKED, START_WAIT, WAITING, READY }
}
