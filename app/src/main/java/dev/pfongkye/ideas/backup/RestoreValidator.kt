package dev.pfongkye.ideas.backup

import java.io.File
import java.util.zip.ZipFile

enum class RejectReason {
    NOT_A_BACKUP,
    MANIFEST_MISSING,
    MANIFEST_UNREADABLE,
    UNKNOWN_FORMAT,
    NEWER_SCHEMA,
    UNSAFE_PATH,
    UNEXPECTED_ENTRY,
    DUPLICATE_ENTRY,
    FILE_MISSING,
    SIZE_MISMATCH,
    HASH_MISMATCH,
    TOO_LARGE,
    DATABASE_MISSING,

    /** Not about the archive: the library changed while the restore was preparing. */
    LIBRARY_CHANGED,
}

sealed interface ValidationResult {
    data class Valid(val manifest: BackupManifest) : ValidationResult

    /** [detail] names the entry or the versions involved. The UI maps [reason] to a localized message. */
    data class Rejected(val reason: RejectReason, val detail: String) : ValidationResult
}

/** How a backup's database version compares to the app's. */
enum class SchemaDecision {
    /** Same version. */
    CURRENT,

    /** Older: accepted, Room migrates it when the database opens. */
    OLDER_MIGRATES,

    /** Newer: made by a newer app. Refused, because this app cannot read it. */
    NEWER_REFUSED,
}

object SchemaCompatibility {
    fun decide(backupVersion: Int, appVersion: Int): SchemaDecision = when {
        backupVersion > appVersion -> SchemaDecision.NEWER_REFUSED
        backupVersion < appVersion -> SchemaDecision.OLDER_MIGRATES
        else -> SchemaDecision.CURRENT
    }
}

/**
 * Checks a backup ZIP completely before anything is changed: manifest, format, schema, entry paths, and
 * size plus SHA-256 of every file. It reads each entry with a byte limit taken from the manifest, so an
 * archive that lies about sizes cannot make it read without end.
 */
class RestoreValidator(
    private val appSchemaVersion: Int,
    private val maxTotalBytes: Long = DEFAULT_MAX_BYTES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    fun validate(file: File, isCancelled: () -> Boolean = { false }): ValidationResult {
        val zip = try {
            ZipFile(file)
        } catch (e: Exception) {
            return ValidationResult.Rejected(RejectReason.NOT_A_BACKUP, e.message.orEmpty())
        }
        zip.use {
            val names = mutableSetOf<String>()
            var count = 0
            for (e in zip.entries()) {
                if (++count > maxEntries) return ValidationResult.Rejected(RejectReason.TOO_LARGE, "more than $maxEntries entries")
                if (!BackupPaths.isSafe(e.name.removeSuffix("/"))) {
                    return ValidationResult.Rejected(RejectReason.UNSAFE_PATH, e.name)
                }
                if (e.isDirectory) continue
                if (!BackupPaths.isAllowed(e.name)) return ValidationResult.Rejected(RejectReason.UNEXPECTED_ENTRY, e.name)
                if (!names.add(e.name)) return ValidationResult.Rejected(RejectReason.DUPLICATE_ENTRY, e.name)
            }
            val manifestEntry = zip.getEntry(BackupManifest.NAME)
                ?: return ValidationResult.Rejected(RejectReason.MANIFEST_MISSING, BackupManifest.NAME)
            if (manifestEntry.size !in 0..MAX_MANIFEST_BYTES) {
                return ValidationResult.Rejected(RejectReason.MANIFEST_UNREADABLE, "size ${manifestEntry.size}")
            }
            val manifest = zip.getInputStream(manifestEntry).use { it.readNBytes((MAX_MANIFEST_BYTES + 1).toInt()) }
                .let { if (it.size > MAX_MANIFEST_BYTES) null else BackupManifest.parse(it.toString(Charsets.UTF_8)) }
                ?: return ValidationResult.Rejected(RejectReason.MANIFEST_UNREADABLE, BackupManifest.NAME)
            if (manifest.formatVersion != BackupManifest.FORMAT_VERSION) {
                return ValidationResult.Rejected(RejectReason.UNKNOWN_FORMAT, "format ${manifest.formatVersion}")
            }
            if (SchemaCompatibility.decide(manifest.schemaVersion, appSchemaVersion) == SchemaDecision.NEWER_REFUSED) {
                return ValidationResult.Rejected(RejectReason.NEWER_SCHEMA, "backup ${manifest.schemaVersion}, app $appSchemaVersion")
            }

            val listed = mutableSetOf<String>()
            var total = 0L
            for (f in manifest.files) {
                if (!BackupPaths.isSafe(f.path)) return ValidationResult.Rejected(RejectReason.UNSAFE_PATH, f.path)
                if (f.path == BackupManifest.NAME || !BackupPaths.isAllowed(f.path)) {
                    return ValidationResult.Rejected(RejectReason.UNEXPECTED_ENTRY, f.path)
                }
                if (!listed.add(f.path)) return ValidationResult.Rejected(RejectReason.DUPLICATE_ENTRY, f.path)
                if (f.size < 0) return ValidationResult.Rejected(RejectReason.SIZE_MISMATCH, f.path)
                total += f.size
                if (total > maxTotalBytes || total < 0) return ValidationResult.Rejected(RejectReason.TOO_LARGE, "over $maxTotalBytes bytes")
            }
            if (BackupPaths.DATABASE !in listed) return ValidationResult.Rejected(RejectReason.DATABASE_MISSING, BackupPaths.DATABASE)
            (names - BackupManifest.NAME - listed).firstOrNull()?.let {
                return ValidationResult.Rejected(RejectReason.UNEXPECTED_ENTRY, it)
            }

            for (f in manifest.files) {
                if (isCancelled()) throw BackupCancelledException()
                val entry = zip.getEntry(f.path) ?: return ValidationResult.Rejected(RejectReason.FILE_MISSING, f.path)
                val (size, hash) = try {
                    zip.getInputStream(entry).use { BackupEngine.sha256(it, limit = f.size) }
                } catch (e: java.io.IOException) {
                    return ValidationResult.Rejected(RejectReason.HASH_MISMATCH, "${f.path}: ${e.message}")
                }
                if (size != f.size) return ValidationResult.Rejected(RejectReason.SIZE_MISMATCH, f.path)
                if (!hash.equals(f.sha256, ignoreCase = true)) return ValidationResult.Rejected(RejectReason.HASH_MISMATCH, f.path)
            }
            return ValidationResult.Valid(manifest)
        }
    }

    companion object {
        const val DEFAULT_MAX_BYTES = 32L * 1024 * 1024 * 1024
        const val DEFAULT_MAX_ENTRIES = 500_000
        private const val MAX_MANIFEST_BYTES = 64L * 1024 * 1024
    }
}
