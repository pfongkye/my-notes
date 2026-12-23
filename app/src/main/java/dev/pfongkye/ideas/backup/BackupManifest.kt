package dev.pfongkye.ideas.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One file of the backup: its path inside the ZIP, size in bytes and SHA-256 (lower case hex). */
@Serializable
data class ManifestFile(val path: String, val size: Long, val sha256: String)

/** What the backup holds, shown to the user before a restore. */
@Serializable
data class ManifestCounts(val captures: Int, val cards: Int, val media: Int)

/**
 * `manifest.json`, the first entry of every backup ZIP. It lists every other entry with size and hash,
 * so a restore can verify the whole archive before it touches the live library.
 */
@Serializable
data class BackupManifest(
    val formatVersion: Int,
    val appVersionName: String,
    val appVersionCode: Long,
    /** Room schema version of the database in the backup. */
    val schemaVersion: Int,
    val createdAt: Long,
    val counts: ManifestCounts,
    val files: List<ManifestFile>,
) {
    fun toJson(): String = JSON.encodeToString(serializer(), this)

    val totalBytes: Long get() = files.sumOf { it.size }

    companion object {
        const val FORMAT_VERSION = 1
        const val NAME = "manifest.json"

        private val JSON = Json { prettyPrint = true; ignoreUnknownKeys = true }

        /** Parses [text], or returns null when it is not a manifest. */
        fun parse(text: String): BackupManifest? =
            try {
                JSON.decodeFromString(serializer(), text)
            } catch (e: Exception) {
                null
            }
    }
}

/** Entry paths of a backup ZIP. Only these locations are ever written or restored. */
object BackupPaths {
    const val DATABASE = "database/ideas.db"
    const val SETTINGS = "settings.json"
    const val MEDIA_PREFIX = "files/media/"
    const val PDF_PREFIX = "noBackupFilesDir/pdf/"
    const val RECEIPTS_PREFIX = "files/expenses/receipts/"

    /** True for a path that is one of the fixed entries or lies under an allowed folder. */
    fun isAllowed(path: String): Boolean =
        path == BackupManifest.NAME || path == DATABASE || path == SETTINGS ||
            (path.startsWith(MEDIA_PREFIX) && path.length > MEDIA_PREFIX.length) ||
            (path.startsWith(PDF_PREFIX) && path.length > PDF_PREFIX.length) ||
            (path.startsWith(RECEIPTS_PREFIX) && path.length > RECEIPTS_PREFIX.length)

    /**
     * True when [path] is a plain relative path: no absolute start, backslash, drive colon, NUL,
     * empty, "." or ".." segment. This is the zip slip guard.
     */
    fun isSafe(path: String): Boolean {
        if (path.isEmpty() || path.startsWith("/") || path.contains('\\') || path.contains(':') || path.contains('\u0000')) return false
        return path.split('/').none { it.isEmpty() || it == "." || it == ".." }
    }
}
