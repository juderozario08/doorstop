package app.doorstop.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import app.doorstop.core.AppRule
import app.doorstop.core.GateState
import app.doorstop.core.HomeSpot
import app.doorstop.core.PassGroup
import app.doorstop.core.PassUse
import app.doorstop.core.PendingChange
import app.doorstop.core.Place
import app.doorstop.core.Unlock
import app.doorstop.core.Wait
import kotlinx.coroutines.flow.Flow

enum class Outcome { LEFT, WAITED, PASS, PEEK }

/** [place] is null when both rules match, because location is not checked then. Never holds coordinates. */
@Entity(tableName = "gate_events")
data class GateEvent(
    val pkg: String,
    val place: Place?,
    val outcome: Outcome,
    val time: Long,
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
)

@Dao
abstract class GateDao {
    @Query("SELECT * FROM app_rules") abstract suspend fun apps(): List<AppRule>
    @Query("SELECT * FROM pass_groups") abstract suspend fun groups(): List<PassGroup>
    @Query("SELECT * FROM pass_uses") abstract suspend fun uses(): List<PassUse>
    @Query("SELECT * FROM waits WHERE boot = :boot") abstract suspend fun waits(boot: Int): List<Wait>
    @Query("SELECT * FROM unlocks WHERE boot = :boot") abstract suspend fun unlocks(boot: Int): List<Unlock>
    @Query("SELECT * FROM pending_changes") abstract suspend fun pending(): List<PendingChange>
    @Query("SELECT * FROM home LIMIT 1") abstract suspend fun home(): HomeSpot?
    @Query("SELECT * FROM gate_events ORDER BY id DESC LIMIT 200") abstract fun history(): Flow<List<GateEvent>>

    @Insert abstract suspend fun add(use: PassUse)
    @Insert abstract suspend fun add(event: GateEvent)
    @Upsert abstract suspend fun put(wait: Wait)
    @Upsert abstract suspend fun put(unlock: Unlock)
    @Query("DELETE FROM waits WHERE pkg = :pkg") abstract suspend fun endWait(pkg: String)

    @Upsert protected abstract suspend fun putApps(apps: List<AppRule>)
    @Upsert protected abstract suspend fun putGroups(groups: List<PassGroup>)
    @Upsert protected abstract suspend fun putPending(pending: List<PendingChange>)
    @Upsert protected abstract suspend fun putHome(home: HomeSpot)
    @Query("DELETE FROM app_rules") protected abstract suspend fun clearApps()
    @Query("DELETE FROM pass_groups") protected abstract suspend fun clearGroups()
    @Query("DELETE FROM pending_changes") protected abstract suspend fun clearPending()

    /** Rules change rarely and are few, so they are rewritten together. */
    @Transaction
    open suspend fun saveRules(state: GateState) {
        clearApps()
        putApps(state.apps.values.toList())
        clearGroups()
        putGroups(state.groups.values.toList())
        clearPending()
        putPending(state.pending)
        state.home?.let { putHome(it) }
    }

    @Transaction
    open suspend fun unlock(unlock: Unlock, use: PassUse?, event: GateEvent) {
        use?.let { add(it) }
        put(unlock)
        add(event)
    }

    /** One tidy-up per service start keeps history from growing forever. */
    @Query("DELETE FROM gate_events WHERE id <= (SELECT MAX(id) FROM gate_events) - 1000")
    abstract suspend fun trimHistory()
}

@Database(
    entities = [
        AppRule::class, PassGroup::class, PassUse::class, Wait::class, Unlock::class,
        PendingChange::class, HomeSpot::class, GateEvent::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class GateDatabase : RoomDatabase() {
    abstract fun dao(): GateDao

    companion object {
        /** Version 1 also gated apps away from home. From version 2, that is opt-in. */
        val ONLY_AT_HOME = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("UPDATE app_rules SET elsewhere_rule = 'NO_LIMIT'")
                db.execSQL("DELETE FROM pending_changes WHERE setting = 'ELSEWHERE_RULE'")
            }
        }
    }
}
