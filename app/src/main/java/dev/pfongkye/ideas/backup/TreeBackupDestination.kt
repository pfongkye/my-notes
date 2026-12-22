package dev.pfongkye.ideas.backup

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** One child of a folder. [id] is whatever the provider needs to address it. */
data class TreeEntry(val id: String, val name: String, val size: Long, val lastModified: Long)

/**
 * The few operations the backup needs from a folder. The real one is [SafDocumentTree] (Storage Access
 * Framework). Tests use an in-memory fake, so the rename and cleanup logic is covered without a provider.
 */
interface DocumentTree {
    /** Lists the folder. Throws when the provider cannot list it. */
    fun children(): List<TreeEntry>

    /** Creates an empty file and returns its id. Throws when the provider refuses. */
    fun create(name: String): String

    fun openOutput(id: String): OutputStream
    fun openInput(id: String): InputStream

    /** Renames the file and returns its new id, or null when the provider cannot rename. */
    fun rename(id: String, newName: String): String?

    fun delete(id: String): Boolean
}

/**
 * Backups in a [DocumentTree].
 *
 * The ZIP is written to `<name>.zip.part` and renamed to `<name>.zip` only after it was closed without
 * error. A file with the final name is therefore never incomplete, even if the app is killed or the provider
 * fails halfway. If the rename fails, the partial file is deleted and the backup is reported as failed
 * ([BackupFailure.RENAME_FAILED]): writing straight to the final name as a fallback was rejected, because a
 * crash during that write would leave a truncated file that looks like a backup.
 */
class TreeBackupDestination(
    private val tree: DocumentTree,
    private val clock: () -> Long = System::currentTimeMillis,
) : BackupDestination {
    private fun children(): List<TreeEntry> = tree.children()

    private fun find(name: String): TreeEntry? = children().firstOrNull { it.name == name }

    override fun list(): List<BackupFileInfo> =
        children().filter { !it.name.endsWith(PART) }.map { BackupFileInfo(it.name, it.size, it.lastModified) }

    override fun openOutput(name: String): OutputStream {
        find(name + PART)?.let { tree.delete(it.id) }
        val id = try {
            tree.create(name + PART)
        } catch (e: IOException) {
            throw BackupException("The folder refused to create $name$PART", e, BackupFailure.FOLDER_ACCESS)
        }
        return try {
            tree.openOutput(id)
        } catch (e: Throwable) {
            runCatching { tree.delete(id) }
            throw e
        }
    }

    override fun finish(name: String) {
        val part = find(name + PART) ?: throw BackupException("$name$PART is missing", failure = BackupFailure.RENAME_FAILED)
        try {
            if (find(name) != null) throw BackupException("$name already exists", failure = BackupFailure.RENAME_FAILED)
            val renamedId = tree.rename(part.id, name)
                ?: throw BackupException("The folder cannot rename files", failure = BackupFailure.RENAME_FAILED)
            // Some providers answer with a different name instead of failing. That is not our backup file.
            val now = children()
            if (now.none { it.id == renamedId && it.name == name } || now.any { it.name == name + PART }) {
                runCatching { tree.delete(renamedId) }
                throw BackupException("The provider did not keep the name $name", failure = BackupFailure.RENAME_FAILED)
            }
        } catch (e: BackupException) {
            runCatching { find(name + PART)?.let { tree.delete(it.id) } }
            throw e
        } catch (e: Exception) {
            runCatching { find(name + PART)?.let { tree.delete(it.id) } }
            throw BackupException("Renaming $name$PART failed", e, BackupFailure.RENAME_FAILED)
        }
    }

    override fun openInput(name: String): InputStream {
        val entry = find(name) ?: throw FileNotFoundException("$name is not in the folder")
        return tree.openInput(entry.id)
    }

    override fun delete(name: String): Boolean {
        val entry = find(name) ?: return false
        return tree.delete(entry.id)
    }

    override fun abort(name: String) {
        find(name + PART)?.let { tree.delete(it.id) }
    }

    override fun cleanupPartials() {
        val now = clock()
        // A recent partial can belong to another device that backs up into the same folder. One with an unknown
        // date is kept too: stray partials are harmless, deleting someone's running backup is not.
        children().filter {
            it.name.startsWith(BackupFormat.PREFIX) && it.name.endsWith(PART) && it.lastModified > 0 && now - it.lastModified > PARTIAL_MAX_AGE_MS
        }.forEach { tree.delete(it.id) }
    }

    companion object {
        const val PART = ".part"

        /** A partial file younger than this is left alone by [cleanupPartials]. */
        const val PARTIAL_MAX_AGE_MS = 24L * 60 * 60 * 1000
    }
}
