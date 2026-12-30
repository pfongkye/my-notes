package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.core.content.edit
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * The choices of the background sync and what it remembers between runs. None of it is secret (no session, no account),
 * so it lives in plain preferences, outside the Keystore value of [BankConnectionStore].
 */
interface BankSyncSettings {
    /** Whether the periodic sync is switched on. */
    var periodic: Boolean

    /** Runs per day the user chose, 1 to [BankSyncPolicy.MAX_PER_DAY]. */
    var perDay: Int

    /** When the last successful sync ended, epoch millis, or null. */
    var lastSyncAt: Long?

    /** When the last "reconnect" notification was posted, to post it at most once a day. */
    var lastReconnectNoticeAt: Long?

    /** Background runs already started on the epoch [day]. */
    fun backgroundRuns(day: Long): Int

    fun addBackgroundRun(day: Long)

    /** Back to the defaults: periodic off, one run a day, nothing remembered. */
    fun reset()
}

/** The numbers behind the schedule, pure so they are tested without WorkManager. */
object BankSyncPolicy {
    /** Enable Banking lets an app read an account without the user present only a few times a day. */
    const val MAX_PER_DAY = 4

    /** WorkManager does not run a periodic work more often than every 15 minutes, and 6 hours is plenty for a bank. */
    const val MIN_INTERVAL_HOURS = 6L

    /** The consent warning shows this many days before it ends. */
    const val RECONNECT_WARNING_DAYS = 7L

    const val RECONNECT_NOTICE_GAP_MS = 24L * 60 * 60 * 1000

    fun clampPerDay(value: Int) = value.coerceIn(1, MAX_PER_DAY)

    /** 24 hours divided by the runs per day, never under [MIN_INTERVAL_HOURS]: 24, 12, 8 and 6 hours. */
    fun intervalHours(perDay: Int): Long = maxOf(MIN_INTERVAL_HOURS, 24L / clampPerDay(perDay))
}

/** In memory, for tests. */
class InMemoryBankSyncSettings : BankSyncSettings {
    override var periodic = false
    override var perDay = 1
    override var lastSyncAt: Long? = null
    override var lastReconnectNoticeAt: Long? = null
    private val runs = mutableMapOf<Long, Int>()

    override fun backgroundRuns(day: Long) = runs[day] ?: 0

    override fun addBackgroundRun(day: Long) {
        runs[day] = backgroundRuns(day) + 1
    }

    override fun reset() {
        periodic = false
        perDay = 1
        lastSyncAt = null
        lastReconnectNoticeAt = null
        runs.clear()
    }
}

/** The real settings. Not part of the settings allow-list, so a restore never turns a sync on for another phone. */
class PrefsBankSyncSettings(context: Context) : BankSyncSettings {
    private val prefs = context.applicationContext.getSharedPreferences("bank_sync", Context.MODE_PRIVATE)

    override var periodic: Boolean
        get() = prefs.getBoolean(KEY_PERIODIC, false)
        set(value) = prefs.edit { putBoolean(KEY_PERIODIC, value) }

    override var perDay: Int
        get() = BankSyncPolicy.clampPerDay(prefs.getInt(KEY_PER_DAY, 1))
        set(value) = prefs.edit { putInt(KEY_PER_DAY, BankSyncPolicy.clampPerDay(value)) }

    override var lastSyncAt: Long?
        get() = if (prefs.contains(KEY_LAST_SYNC)) prefs.getLong(KEY_LAST_SYNC, 0) else null
        set(value) = prefs.edit { if (value == null) remove(KEY_LAST_SYNC) else putLong(KEY_LAST_SYNC, value) }

    override var lastReconnectNoticeAt: Long?
        get() = if (prefs.contains(KEY_NOTICE)) prefs.getLong(KEY_NOTICE, 0) else null
        set(value) = prefs.edit { if (value == null) remove(KEY_NOTICE) else putLong(KEY_NOTICE, value) }

    override fun backgroundRuns(day: Long): Int = if (prefs.getLong(KEY_RUN_DAY, -1) == day) prefs.getInt(KEY_RUN_COUNT, 0) else 0

    override fun addBackgroundRun(day: Long) {
        val count = backgroundRuns(day) + 1
        prefs.edit {
            putLong(KEY_RUN_DAY, day)
            putInt(KEY_RUN_COUNT, count)
        }
    }

    override fun reset() = prefs.edit { clear() }

    private companion object {
        const val KEY_PERIODIC = "periodic"
        const val KEY_PER_DAY = "per_day"
        const val KEY_LAST_SYNC = "last_sync_at"
        const val KEY_NOTICE = "last_reconnect_notice_at"
        const val KEY_RUN_DAY = "run_day"
        const val KEY_RUN_COUNT = "run_count"
    }
}

/** What the background sync tells the user. Both return whether a notification was posted (false without the permission). */
interface BankSyncNotifier {
    fun newDrafts(count: Int): Boolean

    fun reconnect(): Boolean
}

/** What one background run did. */
sealed interface BankRunOutcome {
    data object NotConnected : BankRunOutcome

    /** Already [BankSyncPolicy.MAX_PER_DAY] background runs today. */
    data object DailyLimit : BankRunOutcome

    data class Synced(val result: SyncResult, val notified: Boolean) : BankRunOutcome

    /** The consent ended. [notified] tells whether the "reconnect" notice was posted now (it is posted once a day). */
    data class Reconnect(val notified: Boolean) : BankRunOutcome

    /** A failure that may pass (network, a server error): the worker asks WorkManager to try again. */
    data class Retry(val error: BankException) : BankRunOutcome

    /** A failure that trying again does not fix (bad key, rate limit, unreadable reply). The next period tries again. */
    data class Failed(val error: BankException) : BankRunOutcome
}

/**
 * One background sync, without Android types so it is tested with fakes: refuses beyond the daily limit, runs the
 * sync, tells the user when there are new drafts, and tells them once a day when the consent has ended.
 * Nothing becomes an expense here: new movements only wait in the drafts list.
 */
class BankSyncRunner(
    private val store: BankConnectionStore,
    private val settings: BankSyncSettings,
    private val notifier: BankSyncNotifier,
    private val clock: Clock = Clock.systemDefaultZone(),
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val sync: suspend () -> SyncResult,
) {
    suspend fun run(): BankRunOutcome {
        val connection = store.load()
        if (!connection.connected) return BankRunOutcome.NotConnected
        val now = clock.millis()
        if (!connection.consentActive(now)) return reconnect(now)
        val day = LocalDate.now(clock.withZone(zone)).toEpochDay()
        if (settings.backgroundRuns(day) >= BankSyncPolicy.MAX_PER_DAY) return BankRunOutcome.DailyLimit
        return try {
            val result = sync()
            settings.addBackgroundRun(day)
            settings.lastSyncAt = now
            BankRunOutcome.Synced(result, notified = result.counts.created > 0 && notifier.newDrafts(result.counts.created))
        } catch (e: BankException.ConsentExpired) {
            reconnect(now)
        } catch (e: BankException.Network) {
            // The bank was not reached, so this attempt does not use up one of the day's runs.
            BankRunOutcome.Retry(e)
        } catch (e: BankException) {
            settings.addBackgroundRun(day)
            if (e.retryable && e !is BankException.RateLimited) BankRunOutcome.Retry(e) else BankRunOutcome.Failed(e)
        }
    }

    private fun reconnect(now: Long): BankRunOutcome {
        val last = settings.lastReconnectNoticeAt
        if (last != null && now - last < BankSyncPolicy.RECONNECT_NOTICE_GAP_MS) return BankRunOutcome.Reconnect(false)
        val posted = notifier.reconnect()
        // Only a posted notice starts the gap: without the permission the user may grant it and still get one.
        if (posted) settings.lastReconnectNoticeAt = now
        return BankRunOutcome.Reconnect(posted)
    }
}
