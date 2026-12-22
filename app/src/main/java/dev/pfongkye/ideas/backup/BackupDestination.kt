package dev.pfongkye.ideas.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Where backups are stored. The real implementation is [TreeBackupDestination] over a Storage Access
 * Framework folder; the engine only knows this interface, which also makes it testable with a plain directory.
 *
 * Writing is a transaction: [openOutput], write, close the stream, then [finish]. A file only counts as a
 * backup once [finish] returned. On any failure the engine calls [abort], which must leave nothing behind
 * that looks like a backup.
 */
interface BackupDestination {
    fun list(): List<BackupFileInfo>
    fun openOutput(name: String): OutputStream
    fun openInput(name: String): InputStream
    fun delete(name: String): Boolean

    /** Called after the output stream was closed without error. Makes the written file visible as [name]. */
    fun finish(name: String) {}

    /** Removes what [openOutput] started for [name] and was not finished. Never removes a finished backup. */
    fun abort(name: String) {
        delete(name)
    }

    /** Removes incomplete files left by an earlier run that was killed. */
    fun cleanupPartials() {}
}

/** A destination in a normal directory. Used by tests and as a fake for the SAF folder. */
class DirectoryBackupDestination(private val dir: File) : BackupDestination {
    override fun list(): List<BackupFileInfo> =
        dir.listFiles().orEmpty().filter { it.isFile }.map { BackupFileInfo(it.name, it.length(), it.lastModified()) }

    override fun openOutput(name: String): OutputStream = File(dir.apply { mkdirs() }, name).outputStream()

    override fun openInput(name: String): InputStream = File(dir, name).inputStream()

    override fun delete(name: String): Boolean = File(dir, name).delete()
}
