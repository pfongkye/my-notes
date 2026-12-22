package dev.pfongkye.ideas.backupspike

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import java.io.IOException

/** What a write or a read measured. [nanos] covers the whole operation including close. */
data class Timed(val bytes: Long, val nanos: Long, val sha256: String)

/**
 * Storage Access Framework calls of the experimental backup spike. It only works inside the folder
 * the user picked and touches no library data. Not testable in the JVM: needs a real provider.
 */
class SafSpike(private val context: Context) {
    private val resolver get() = context.contentResolver

    private fun treeRoot(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** Whether the app still holds read and write permission for [tree] (checked after a restart too). */
    fun hasPersistedAccess(tree: Uri): Boolean = resolver.persistedUriPermissions.any {
        it.uri == tree && it.isReadPermission && it.isWritePermission
    }

    /** The label of the app that provides the folder, when Android lets us resolve it. */
    fun providerLabel(authority: String): String? = try {
        context.packageManager.resolveContentProvider(authority, 0)?.loadLabel(context.packageManager)?.toString()
    } catch (_: Exception) {
        null
    }

    /** Lists the folder once. Returns the error text, or null when listing worked. */
    fun listError(tree: Uri): String? = try {
        children(tree).size
        null
    } catch (e: Exception) {
        describe(e)
    }

    private fun children(tree: Uri): List<Pair<String, String>> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val result = mutableListOf<Pair<String, String>>()
        val cursor = resolver.query(uri, columns, null, null, null) ?: throw IOException("The provider returned no listing")
        cursor.use { while (it.moveToNext()) result += it.getString(0) to it.getString(1) }
        return result
    }

    private fun find(tree: Uri, name: String): Uri? =
        children(tree).firstOrNull { it.second == name }?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it.first) }

    /** Replaces any file of that name, then writes it with [writer], which returns the SHA-256 of what it wrote. */
    fun write(tree: Uri, name: String, mime: String, writer: (java.io.OutputStream) -> String): Timed {
        find(tree, name)?.let { old ->
            if (!DocumentsContract.deleteDocument(resolver, old)) throw IOException("Could not replace the old $name")
        }
        val doc = DocumentsContract.createDocument(resolver, treeRoot(tree), mime, name)
            ?: throw IOException("The provider refused to create $name")
        val start = System.nanoTime()
        var sha = ""
        var written = 0L
        val out = resolver.openOutputStream(doc, "w") ?: throw IOException("The provider gave no stream for $name")
        out.use {
            val counting = CountingStream(it)
            sha = writer(counting)
            counting.flush()
            written = counting.count
        }
        return Timed(written, System.nanoTime() - start, sha)
    }

    /** Finds [name] again in the folder (no cached Uri) and hashes its content. */
    fun read(tree: Uri, name: String, onProgress: (Long) -> Unit): Timed {
        val doc = find(tree, name) ?: throw FileNotFoundException("$name is not in the folder")
        val start = System.nanoTime()
        val input = resolver.openInputStream(doc) ?: throw IOException("The provider gave no stream for $name")
        val (bytes, sha) = input.use { SpikeMath.digest(it, onProgress) }
        return Timed(bytes, System.nanoTime() - start, sha)
    }

    companion object {
        fun describe(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim().take(300)
    }
}

private class CountingStream(private val inner: java.io.OutputStream) : java.io.OutputStream() {
    var count = 0L
        private set

    override fun write(b: Int) {
        inner.write(b)
        count++
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        inner.write(b, off, len)
        count += len
    }

    override fun flush() = inner.flush()
}
