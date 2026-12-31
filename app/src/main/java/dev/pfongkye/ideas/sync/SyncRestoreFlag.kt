package dev.pfongkye.ideas.sync

import android.content.Context
import androidx.core.content.edit

/**
 * Says "the database was just replaced by a backup". It lives outside the database on purpose: the restored database
 * carries the log numbers and epoch of the moment the backup was made, which other phones may have moved past, so the
 * next `SyncLog.capture` must start a new epoch and peers then read this phone's log from the start (applying is
 * idempotent, so this costs time only).
 *
 * `RestoreApplier` calls [request] after the swap. The sync code reads [isRequested], passes it as `resetEpoch` to
 * `capture` and calls [clear] once that returned, so a crash in between does not lose the request.
 */
interface SyncRestoreFlag {
    fun request()

    fun isRequested(): Boolean

    fun clear()

    /** For restores that do not sync, and for tests that do not look at the flag. */
    object None : SyncRestoreFlag {
        override fun request() = Unit

        override fun isRequested(): Boolean = false

        override fun clear() = Unit
    }
}

/** Keeps the flag in a private preferences file (the cloud backup rules exclude all shared preferences). */
class PrefsSyncRestoreFlag(context: Context) : SyncRestoreFlag {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // commit(), not apply(): the process is restarted right after a restore.
    override fun request() = prefs.edit(commit = true) { putBoolean(KEY, true) }

    override fun isRequested(): Boolean = prefs.getBoolean(KEY, false)

    override fun clear() = prefs.edit(commit = true) { remove(KEY) }

    private companion object {
        const val FILE = "household_sync_flags"
        const val KEY = "reset_epoch"
    }
}
