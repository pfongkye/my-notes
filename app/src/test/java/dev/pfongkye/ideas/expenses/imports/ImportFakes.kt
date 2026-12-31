package dev.pfongkye.ideas.expenses.imports

import java.io.ByteArrayInputStream
import java.io.InputStream

/** Synthetic receipt bytes: a PDF header plus a marker, so each marker is a different file. */
fun pdfBytes(marker: String) = "%PDF-1.4\nsynthetic $marker\n".toByteArray()

fun imageBytes(marker: String) = "synthetic image $marker".toByteArray()

class FakeSource(
    override val name: String?,
    override val mime: String?,
    private val bytes: ByteArray,
    private val failOpen: Boolean = false,
) : ReceiptSource {
    override fun open(): InputStream? {
        if (failOpen) throw java.io.IOException("gone")
        return ByteArrayInputStream(bytes)
    }
}

class MemoryFolderStore : ReceiptFolderStore {
    override var treeUri: String? = null
    override var nameFilter: String = ""
    override var autoCheck: Boolean = false
    override var lastCheckAt: Long = 0
    override var lastResult: ImportSummary? = null
    override var status: ReceiptFolderStatus = ReceiptFolderStatus.NOT_SET
    override var seen: Set<String> = emptySet()
}

/** A folder in memory. Only reads exist on [FolderLister], [calls] proves nothing else was asked of it. */
class FakeLister : FolderLister {
    val files = LinkedHashMap<String, Pair<FolderEntry, ByteArray>>()
    val calls = mutableListOf<String>()
    var permission = true
    var throwOnList = false
    val persisted = mutableListOf<String>()
    val released = mutableListOf<String>()

    fun put(id: String, name: String, mime: String?, bytes: ByteArray, modified: Long = 1, dir: Boolean = false) {
        files[id] = FolderEntry(id, name, mime, modified, bytes.size.toLong(), dir) to bytes
    }

    override fun hasPermission(tree: String): Boolean = permission

    override fun list(tree: String): List<FolderEntry> {
        calls += "list"
        if (throwOnList) throw SecurityException("revoked")
        return files.values.map { it.first }
    }

    override fun open(tree: String, entry: FolderEntry): InputStream? {
        calls += "open:${entry.documentId}"
        return ByteArrayInputStream(files.getValue(entry.documentId).second)
    }

    override fun persist(tree: String) {
        persisted += tree
    }

    override fun release(tree: String) {
        released += tree
    }
}
