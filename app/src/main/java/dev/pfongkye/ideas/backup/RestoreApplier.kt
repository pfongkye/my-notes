package dev.pfongkye.ideas.backup

import java.io.File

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
        /**
         * [LibraryStamp] of the live library taken when the restore started. If the library differs right
         * before the swap, the restore is refused instead of moving new captures into the safety folder.
         * Null takes the stamp when this call starts.
         */
        libraryStamp: Long? = null,
        /** Called before each swap step with its name. Tests use it to inject a failure. */
        beforeStep: (String) -> Unit = {},
        now: Long = System.currentTimeMillis(),
    ): RestoreResult {
        val expectedStamp = libraryStamp ?: LibraryStamp.of(targets)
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

        if (LibraryStamp.of(targets) != expectedStamp) {
            staging.deleteRecursively()
            return RestoreResult.Rejected(RejectReason.LIBRARY_CHANGED, "the library changed during the restore")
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
            // The plan is written before the first move, so that a process that dies half way can be repaired
            // at the next start (see RestoreRecovery).
            val plan = live.withIndex().filter { it.value.first.exists() }
                .map { (i, pair) -> Move(pair.first, File(safety, "$i-${pair.first.name}")) }
            RestoreRecovery.writeMarker(targets.workDir, plan.map { it.from to it.to })
            for (m in plan) {
                beforeStep("safety:${m.from.name}")
                move(m.from, m.to)
                moved += m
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
            if (ok) {
                safety.deleteRecursively()
                RestoreRecovery.clearMarker(targets.workDir)
            }
            return RestoreResult.Failed(e.message ?: e.javaClass.simpleName, rolledBack = ok)
        }
        RestoreRecovery.clearMarker(targets.workDir)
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

internal fun move(from: File, to: File) {
    to.parentFile?.mkdirs()
    try {
        java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
        java.nio.file.Files.move(from.toPath(), to.toPath())
    }
}

/**
 * A number that changes when the live library changes: size and modification time of the database and its
 * write-ahead log, and of every media and PDF file. The `-shm` file is left out because opening the database
 * touches it. Used to refuse a restore when something was captured while it was preparing.
 */
object LibraryStamp {
    fun of(targets: RestoreTargets): Long {
        var h = 17L
        fun add(f: File) {
            h = h * 31 + f.path.hashCode()
            h = h * 31 + f.length()
            h = h * 31 + f.lastModified()
        }
        add(targets.databaseFile)
        add(File(targets.databaseFile.path + "-wal"))
        for (dir in listOf(targets.mediaDir, targets.pdfDir)) {
            dir.walkTopDown().filter { it.isFile }.sortedBy { it.path }.forEach(::add)
        }
        return h
    }
}

/**
 * Repairs a swap that was cut short by a killed process. [RestoreApplier] writes a marker listing every
 * `live -> safety` move before the first one and removes it when the swap ended (done, or rolled back
 * completely). If a marker is found at start, each live item is replaced by its safety item again.
 * Must run before the database is opened.
 */
object RestoreRecovery {
    private const val MARKER = "swap-in-progress"

    fun writeMarker(workDir: File, moves: List<Pair<File, File>>) {
        workDir.mkdirs()
        val tmp = File(workDir, "$MARKER.tmp")
        tmp.writeText(moves.joinToString("") { "${it.first.path}\t${it.second.path}\n" })
        move(tmp, File(workDir, MARKER))
    }

    fun clearMarker(workDir: File) {
        File(workDir, MARKER).delete()
    }

    /** Returns true when a swap was found and every item is back in place. */
    fun recover(workDir: File): Boolean {
        val marker = File(workDir, MARKER)
        if (!marker.exists()) return false
        val moves = marker.readLines().mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 }?.let { File(it[0]) to File(it[1]) }
        }
        var ok = true
        for ((live, safety) in moves.asReversed()) {
            if (!safety.exists()) continue
            try {
                if (live.exists()) live.deleteRecursively()
                move(safety, live)
            } catch (e: Exception) {
                ok = false
            }
        }
        if (ok) {
            File(workDir, "staging").deleteRecursively()
            marker.delete()
        }
        return ok
    }

    /** Deletes the safety copies. Call after [recover], when the library is in a known good state. */
    fun deleteSafetyCopies(workDir: File) {
        if (File(workDir, MARKER).exists()) return
        File(workDir, "safety").deleteRecursively()
    }
}
