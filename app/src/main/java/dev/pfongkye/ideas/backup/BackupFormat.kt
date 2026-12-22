package dev.pfongkye.ideas.backup

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.Locale

/** A backup file found in the destination folder. */
data class BackupFileInfo(val name: String, val size: Long, val lastModified: Long)

/** Pure helpers: file names, ordering, the reminder rule and byte formatting. No Android API. */
object BackupFormat {
    const val PREFIX = "ideas-backup-"
    const val SUFFIX = ".zip"
    const val REMINDER_DAYS = 7L

    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
    private val namePattern = Regex("""ideas-backup-(\d{8}-\d{6})\.zip""")

    /** `ideas-backup-yyyyMMdd-HHmmss.zip` in [zone] (the device time zone by default). */
    fun fileName(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        PREFIX + stamp.format(Instant.ofEpochMilli(epochMillis).atZone(zone)) + SUFFIX

    /** Moment the name stands for in [zone], or null when [name] is not a backup file name. */
    fun parseName(name: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val text = namePattern.matchEntire(name)?.groupValues?.get(1) ?: return null
        return try {
            LocalDateTime.parse(text, stamp).atZone(zone).toInstant().toEpochMilli()
        } catch (e: DateTimeParseException) {
            null
        }
    }

    /** Only well named backups, newest first. Partial files and foreign files are dropped. */
    fun sortBackups(files: List<BackupFileInfo>, zone: ZoneId = ZoneId.systemDefault()): List<BackupFileInfo> =
        files.mapNotNull { f -> parseName(f.name, zone)?.let { it to f } }
            .sortedWith(compareByDescending<Pair<Long, BackupFileInfo>> { it.first }.thenByDescending { it.second.lastModified }.thenBy { it.second.name })
            .map { it.second }

    /** Remind when there is something to lose and the last backup is missing or at least 7 days old. */
    fun shouldRemind(nowMillis: Long, lastBackupMillis: Long?, hasLibrary: Boolean): Boolean {
        if (!hasLibrary) return false
        if (lastBackupMillis == null) return true
        return nowMillis - lastBackupMillis >= REMINDER_DAYS * 24 * 60 * 60 * 1000
    }

    /** French size with binary steps: "512 octets", "3,4 Ko", "20,0 Mo", "1,5 Go". The space is a no-break space. */
    fun formatBytesFr(bytes: Long): String {
        val nbsp = "\u00A0"
        val b = maxOf(0L, bytes)
        if (b < 1024) return "$b${nbsp}${if (b == 1L) "octet" else "octets"}"
        val units = listOf("Ko", "Mo", "Go", "To")
        var value = b.toDouble()
        var i = -1
        while (value >= 1024 && i < units.lastIndex) {
            value /= 1024
            i++
        }
        return String.format(Locale.FRANCE, "%.1f", value) + nbsp + units[i]
    }
}
