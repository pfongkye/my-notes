package dev.pfongkye.ideas.backup

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where a restore writes. [workDir] must be app-private, not a cache, and on the same file system as the
 * live data (use `noBackupFilesDir/backup-work`), so that moves are renames.
 */
class RestoreTargets(
    val databaseFile: File,
    val mediaDir: File,
    val pdfDir: File,
    val workDir: File,
    val settings: SettingsBackup,
    val appSchemaVersion: Int,
    /** Closes the Room database. Called once, after the backup is validated and unpacked, before the swap. */
    val closeDatabase: () -> Unit,
)

sealed interface RestoreResult {
    /** [safetyDir] holds the library as it was before the restore. */
    data class Success(val manifest: BackupManifest, val safetyDir: File) : RestoreResult

    data class Rejected(val reason: RejectReason, val detail: String) : RestoreResult

    /** The swap failed. [rolledBack] tells whether the previous library is back in place. */
    data class Failed(val message: String, val rolledBack: Boolean) : RestoreResult
}

/**
 * Replaces the library with the content of a backup.
 *
 * 1. Validate the whole ZIP (hashes included). Nothing live is touched on failure.
 * 2. Unpack into a staging folder and check the database (version, quick_check).
 * 3. Close the database, then move the live database files, media and PDF folders into a safety folder
 *    (renames, so the safety copy is complete and cheap), move the staged ones into place, apply settings.
 * 4. Any failure in step 3 rolls back: staged items are removed, the safety items are moved back and the
 *    previous settings are restored.
 *
 * The caller must stop background work first and restart the process afterwards, because the database
 * object was closed. The newest safety folder is kept after a success, older ones are deleted.
 */
class RestoreApplier(private val targets: RestoreTargets) {
    private class Move(val from: File, val to: File)

    fun apply(
        zipFile: File,
        isCancelled: () -> Boolean = { false },
        /** Called before each swap step with its name. Tests use it to inject a failure. */
        beforeStep: (String) -> Unit = {},
        now: Long = System.currentTimeMillis(),
    ): RestoreResult {
        val manifest = when (val v = RestoreValidator(targets.appSchemaVersion).validate(zipFile, isCancelled)) {
            is ValidationResult.Rejected -> return RestoreResult.Rejected(v.reason, v.detail)
            is ValidationResult.Valid -> v.manifest
        }
        val staging = File(targets.workDir, "staging").apply { deleteRecursively(); mkdirs() }
        try {
            unpack(zipFile, manifest, staging, isCancelled)
            val stagedDb = File(staging, BackupPaths.DATABASE)
            if (DatabaseSnapshot.userVersion(stagedDb) != manifest.schemaVersion) {
                return RestoreResult.Rejected(RejectReason.DATABASE_MISSING, "database version differs from manifest")
            }
            if (!DatabaseSnapshot.isIntact(stagedDb)) return RestoreResult.Rejected(RejectReason.DATABASE_MISSING, "database failed quick_check")
        } catch (e: BackupCancelledException) {
            staging.deleteRecursively()
            throw e
        } catch (e: Exception) {
            staging.deleteRecursively()
            return RestoreResult.Failed("unpack failed: ${e.message}", rolledBack = true)
        }

        val safety = File(targets.workDir, "safety/$now").apply { deleteRecursively(); mkdirs() }
        val moved = mutableListOf<Move>()
        val installed = mutableListOf<File>()
        val previousSettings = targets.settings.exportJson()
        var settingsApplied = false
        try {
            beforeStep("close")
            targets.closeDatabase()

            val live = listOf(
                targets.databaseFile to File(staging, BackupPaths.DATABASE),
                File(targets.databaseFile.path + "-wal") to null,
                File(targets.databaseFile.path + "-shm") to null,
                File(targets.databaseFile.path + "-journal") to null,
                targets.mediaDir to File(staging, "files/media"),
                targets.pdfDir to File(staging, "noBackupFilesDir/pdf"),
            )
            for ((i, pair) in live.withIndex()) {
                val (current, _) = pair
                if (!current.exists()) continue
                beforeStep("safety:${current.name}")
                val dest = File(safety, "$i-${current.name}")
                move(current, dest)
                moved += Move(current, dest)
            }
            for ((current, staged) in live) {
                if (staged == null || !staged.exists()) continue
                beforeStep("install:${current.name}")
                current.parentFile?.mkdirs()
                move(staged, current)
                installed += current
            }
            beforeStep("settings")
            File(staging, BackupPaths.SETTINGS).takeIf { it.exists() }?.let {
                settingsApplied = true
                targets.settings.restoreJson(it.readText())
            }
        } catch (e: Throwable) {
            val ok = rollback(installed, moved, previousSettings, settingsApplied)
            staging.deleteRecursively()
            if (ok) safety.deleteRecursively()
            return RestoreResult.Failed(e.message ?: e.javaClass.simpleName, rolledBack = ok)
        }
        staging.deleteRecursively()
        File(targets.workDir, "safety").listFiles()?.filter { it != safety }?.forEach { it.deleteRecursively() }
        return RestoreResult.Success(manifest, safety)
    }

    private fun rollback(installed: List<File>, moved: List<Move>, settingsJson: String, settingsApplied: Boolean): Boolean {
        var ok = true
        for (f in installed.asReversed()) if (!f.deleteRecursively()) ok = false
        for (m in moved.asReversed()) {
            try {
                m.to.takeIf { it.exists() }?.let { move(it, m.from) }
            } catch (e: Exception) {
                ok = false
            }
        }
        if (settingsApplied) {
            try {
                targets.settings.restoreJson(settingsJson)
            } catch (e: Exception) {
                ok = false
            }
        }
        return ok
    }

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath())
        }
    }

    private fun unpack(zipFile: File, manifest: BackupManifest, staging: File, isCancelled: () -> Boolean) {
        val root = staging.canonicalFile
        java.util.zip.ZipFile(zipFile).use { zip ->
            for (f in manifest.files) {
                if (isCancelled()) throw BackupCancelledException()
                val out = File(root, f.path).canonicalFile
                check(out.path.startsWith(root.path + File.separator)) { "path escapes staging: ${f.path}" }
                out.parentFile?.mkdirs()
                zip.getInputStream(zip.getEntry(f.path)).use { input ->
                    out.outputStream().use { input.copyTo(it, BackupEngine.BUFFER) }
                }
            }
        }
    }
}
