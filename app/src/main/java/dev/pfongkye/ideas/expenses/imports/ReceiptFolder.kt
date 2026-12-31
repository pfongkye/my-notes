package dev.pfongkye.ideas.expenses.imports

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream

/** Where the watched folder stands. NEEDS_REPICK: the permission on the folder is gone, nothing is imported until it is picked again. */
enum class ReceiptFolderStatus { NOT_SET, OK, NEEDS_REPICK }

/** One direct child of the watched folder. */
data class FolderEntry(
    val documentId: String,
    val name: String,
    val mime: String?,
    val lastModified: Long,
    val size: Long,
    val isDirectory: Boolean = false,
) {
    /** Identifies a version of the file, so an unchanged file is not even opened again. */
    val signature: String get() = "$documentId|$lastModified|$size"
}

/**
 * Reads a folder the user picked. The scanner only lists and reads: nothing here writes, renames or deletes. Behind an
 * interface so tests need no document provider. [list] throws [SecurityException] when the permission is gone.
 */
interface FolderLister {
    fun hasPermission(tree: String): Boolean

    fun list(tree: String): List<FolderEntry>

    fun open(tree: String, entry: FolderEntry): InputStream?

    /** Keeps the read permission across restarts. */
    fun persist(tree: String)

    fun release(tree: String)
}

/** The folder settings and the memory of the checks. */
interface ReceiptFolderStore {
    var treeUri: String?
    var nameFilter: String
    var autoCheck: Boolean
    var lastCheckAt: Long
    var lastResult: ImportSummary?
    var status: ReceiptFolderStatus

    /** [FolderEntry.signature] of files already handled, only a shortcut: the hash decides. */
    var seen: Set<String>
}

/** [FolderLister] on the Storage Access Framework (DocumentsContract and ContentResolver). */
class AndroidFolderLister(context: Context) : FolderLister {
    private val resolver = context.applicationContext.contentResolver

    override fun hasPermission(tree: String): Boolean =
        resolver.persistedUriPermissions.any { it.isReadPermission && it.uri.toString() == tree }

    override fun list(tree: String): List<FolderEntry> {
        val treeUri = Uri.parse(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val entries = ArrayList<FolderEntry>()
        // A null cursor means the provider is gone: treat it like a lost folder.
        val cursor = resolver.query(children, columns, null, null, null) ?: throw SecurityException("folder not readable")
        cursor.use {
            while (it.moveToNext()) {
                val mime = it.getString(2)
                entries += FolderEntry(
                    documentId = it.getString(0),
                    name = it.getString(1).orEmpty(),
                    mime = mime,
                    lastModified = if (it.isNull(3)) 0 else it.getLong(3),
                    size = if (it.isNull(4)) -1 else it.getLong(4),
                    isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                )
            }
        }
        return entries
    }

    override fun open(tree: String, entry: FolderEntry): InputStream? =
        resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(Uri.parse(tree), entry.documentId))

    override fun persist(tree: String) {
        resolver.takePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun release(tree: String) {
        try {
            resolver.releasePersistableUriPermission(Uri.parse(tree), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Already gone.
        }
    }
}
