package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.ImportException
import dev.pfongkye.ideas.data.MediaFiles
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * Receipt images of expenses, in app-private storage (`files/expenses/receipts`). The database keeps only the file
 * name. The folder is part of a backup, see `BackupPaths.RECEIPTS_PREFIX`.
 */
class ReceiptStore(val dir: File) {
    /** Copies [input] to a new file and returns its name. Nothing is kept when the image is too large. */
    fun import(input: InputStream, extension: String, maxBytes: Long = MediaFiles.MAX_IMPORT_BYTES): String {
        dir.mkdirs()
        val name = "${UUID.randomUUID()}.${extension.lowercase().filter { it.isLetterOrDigit() }.ifEmpty { "jpg" }}"
        val file = File(dir, name)
        try {
            file.outputStream().use { out ->
                val buffer = ByteArray(8192)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw ImportException("receipt too large")
                    out.write(buffer, 0, n)
                }
            }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        return name
    }

    /** The file called [name], or null when the name is not a plain file name or the file is gone. */
    fun file(name: String?): File? {
        if (name.isNullOrEmpty() || name.contains('/') || name.contains('\\') || name.startsWith(".")) return null
        return File(dir, name).takeIf { it.isFile }
    }

    fun delete(name: String?) {
        file(name)?.delete()
    }

    fun clear() {
        dir.deleteRecursively()
    }

    /**
     * Deletes every file that no expense refers to (left by a crash, or by an expense deleted without undo). A file
     * younger than [minAgeMs] is kept: it may belong to a sheet that is still open, for example when the camera app
     * made Android restart this app and the sheet was restored with its receipt.
     */
    fun sweep(referenced: Set<String>, minAgeMs: Long = 0, now: Long = System.currentTimeMillis()) {
        dir.listFiles()?.filter { it.isFile && it.name !in referenced && now - it.lastModified() >= minAgeMs }?.forEach { it.delete() }
    }
}
