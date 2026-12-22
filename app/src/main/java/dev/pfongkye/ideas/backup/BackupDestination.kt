package dev.pfongkye.ideas.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Where backups are stored. The real implementation over a Storage Access Framework folder comes later;
 * the engine only knows this interface, which also makes it testable with a plain directory.
 */
interface BackupDestination {
    fun list(): List<BackupFileInfo>
    fun openOutput(name: String): OutputStream
    fun openInput(name: String): InputStream
    fun delete(name: String): Boolean
}

/** A destination in a normal directory. Used by tests and as a fake for the SAF folder. */
class DirectoryBackupDestination(private val dir: File) : BackupDestination {
    override fun list(): List<BackupFileInfo> =
        dir.listFiles().orEmpty().filter { it.isFile }.map { BackupFileInfo(it.name, it.length(), it.lastModified()) }

    override fun openOutput(name: String): OutputStream = File(dir.apply { mkdirs() }, name).outputStream()

    override fun openInput(name: String): InputStream = File(dir, name).inputStream()

    override fun delete(name: String): Boolean = File(dir, name).delete()
}
