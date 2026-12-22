package dev.pfongkye.ideas.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * A folder picked with `ACTION_OPEN_DOCUMENT_TREE`, through [DocumentsContract]. Not testable in the JVM:
 * it needs a real provider (local storage, Google Drive, Nextcloud...). The logic on top of it is in
 * [TreeBackupDestination], which has JVM tests with a fake [DocumentTree].
 */
class SafDocumentTree(private val context: Context, private val tree: Uri) : DocumentTree {
    private val resolver get() = context.contentResolver

    private fun doc(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    override fun children(): List<TreeEntry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val result = mutableListOf<TreeEntry>()
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("The provider returned no listing")
        cursor.use {
            while (it.moveToNext()) {
                if (it.getString(4) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                result += TreeEntry(it.getString(0), it.getString(1), if (it.isNull(2)) 0 else it.getLong(2), if (it.isNull(3)) 0 else it.getLong(3))
            }
        }
        return result
    }

    /**
     * The partial file gets the generic binary type: with `application/zip` some providers append `.zip`
     * to a name that does not end with it, which would turn `x.zip.part` into `x.zip.part.zip`.
     */
    override fun create(name: String): String {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val created = DocumentsContract.createDocument(resolver, root, "application/octet-stream", name)
            ?: throw IOException("The provider refused to create $name")
        return DocumentsContract.getDocumentId(created)
    }

    override fun openOutput(id: String): OutputStream =
        resolver.openOutputStream(doc(id), "w") ?: throw IOException("The provider gave no stream")

    override fun openInput(id: String): InputStream =
        resolver.openInputStream(doc(id)) ?: throw FileNotFoundException("The provider gave no stream")

    override fun rename(id: String, newName: String): String? =
        DocumentsContract.renameDocument(resolver, doc(id), newName)?.let { DocumentsContract.getDocumentId(it) }

    override fun delete(id: String): Boolean = DocumentsContract.deleteDocument(resolver, doc(id))
}

/** Permission, provider name, listing and manifest peeking for the picked folder. */
class SafFolderAccess(private val context: Context) : FolderAccess {
    private fun treeOf(text: String): DocumentTree = SafDocumentTree(context, Uri.parse(text))

    override fun persist(tree: String): String? = try {
        context.contentResolver.takePersistableUriPermission(
            Uri.parse(tree),
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
        null
    } catch (e: Exception) {
        "${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim().take(300)
    }

    override fun hasAccess(tree: String): Boolean {
        val uri = Uri.parse(tree)
        return context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission }
    }

    override fun authority(tree: String): String? = Uri.parse(tree).authority

    /** The label of the app that provides the folder, when Android lets us resolve it. */
    override fun providerLabel(tree: String): String? = try {
        authority(tree)?.let { context.packageManager.resolveContentProvider(it, 0)?.loadLabel(context.packageManager)?.toString() }
    } catch (_: Exception) {
        null
    }

    override fun list(tree: String): List<BackupFileInfo> =
        TreeBackupDestination(treeOf(tree)).list()

    override fun delete(tree: String, name: String): Boolean = TreeBackupDestination(treeOf(tree)).delete(name)

    override fun peekManifest(tree: String?, source: RestoreSource): BackupManifest? =
        openSource(tree, source).use { BackupVerifier.peekManifest(it) }

    /** Opens the backup to restore. For a picked file the Uri comes from `OpenDocument`, which grants read access. */
    fun openSource(tree: String?, source: RestoreSource): InputStream = when (source) {
        is RestoreSource.InFolder -> {
            requireNotNull(tree) { "no folder" }
            TreeBackupDestination(treeOf(tree)).openInput(source.name)
        }
        is RestoreSource.PickedFile ->
            context.contentResolver.openInputStream(Uri.parse(source.uri)) ?: throw FileNotFoundException("The provider gave no stream")
    }
}
