package dev.pfongkye.ideas.backup

import android.content.Context
import androidx.core.content.edit

/**
 * The chosen folder and the last backup time, in their own preferences file. It is not in the settings
 * allow-list, so a restore never changes it: the folder choice belongs to this device.
 */
class BackupPrefs(context: Context) : BackupFolderStore {
    private val prefs = context.applicationContext.getSharedPreferences("backup_state", Context.MODE_PRIVATE)

    override var folder: String?
        get() = prefs.getString(KEY_FOLDER, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_FOLDER) else putString(KEY_FOLDER, value) }

    override var lastBackupAt: Long?
        get() = if (prefs.contains(KEY_LAST)) prefs.getLong(KEY_LAST, 0) else null
        set(value) = prefs.edit { if (value == null) remove(KEY_LAST) else putLong(KEY_LAST, value) }

    override var dismissedJobId: String?
        get() = prefs.getString(KEY_DISMISSED, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_DISMISSED) else putString(KEY_DISMISSED, value) }

    private companion object {
        const val KEY_FOLDER = "folder"
        const val KEY_LAST = "last_backup_at"
        const val KEY_DISMISSED = "dismissed_job"
    }
}
