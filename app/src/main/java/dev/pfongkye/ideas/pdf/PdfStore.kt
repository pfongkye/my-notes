package dev.pfongkye.ideas.pdf

import dev.pfongkye.ideas.data.ImportException
import dev.pfongkye.ideas.data.MediaFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.util.UUID

/** What a PDF contains as far as forms go. Mirrors the `PdfRenderer.PDF_FORM_TYPE_*` constants without needing the platform. */
enum class PdfFormType { NONE, ACRO_FORM, XFA }

/** Facts read from a PDF when it is imported. */
data class PdfProbe(val pageCount: Int, val formType: PdfFormType)

/** One stored PDF, as saved in `meta.json` of its folder. */
@Serializable
data class PdfDocumentMeta(
    val id: String,
    val name: String,
    val createdAt: Long,
    val updatedAt: Long,
    val pageCount: Int,
    val formType: PdfFormType,
    /** True once "Save a copy" wrote `filled.pdf`. */
    val filled: Boolean = false,
)

/**
 * The PDFs of the forms module, one folder each under [root]: `original.pdf` (never changed), `meta.json`,
 * `overlay.json` (the flat-mode edits), `filled.pdf` (the saved copy) and `thumb.png`. Plain files, no database:
 * the module has no relations to other data and deleting a folder deletes a document completely.
 */
class PdfStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun dir(id: String): File {
        require(id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' }) { "bad document id" }
        return File(root, id)
    }

    fun original(id: String) = File(dir(id), "original.pdf")
    fun overlay(id: String) = File(dir(id), "overlay.json")
    fun filled(id: String) = File(dir(id), "filled.pdf")
    fun thumb(id: String) = File(dir(id), "thumb.png")
    private fun metaFile(id: String) = File(dir(id), "meta.json")

    /** Stored documents, most recently changed first. Folders without readable metadata are skipped. */
    fun list(): List<PdfDocumentMeta> =
        (root.listFiles { f -> f.isDirectory }.orEmpty().mapNotNull { get(it.name) })
            .sortedByDescending { it.updatedAt }

    fun get(id: String): PdfDocumentMeta? = try {
        metaFile(id).takeIf { it.isFile }?.let { json.decodeFromString<PdfDocumentMeta>(it.readText()) }
    } catch (e: Exception) {
        null
    }

    /**
     * Copies [input] into a new document named [name]. [probe] reads the page count and form type from the copy;
     * when it throws, or the data is not a PDF or is larger than [MAX_BYTES], nothing is kept and [ImportException]
     * is thrown.
     */
    fun import(input: InputStream, name: String, probe: (File) -> PdfProbe): PdfDocumentMeta {
        val id = UUID.randomUUID().toString()
        val folder = dir(id).apply { mkdirs() }
        try {
            val target = original(id)
            var total = 0L
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) throw ImportException("PDF too large")
                    out.write(buffer, 0, n)
                }
            }
            val head = target.inputStream().use { it.readNBytes(1024) }
            if (!MediaFiles.looksLikePdf(head)) throw ImportException("not a PDF")
            val info = try {
                probe(target)
            } catch (e: Exception) {
                throw ImportException("PDF cannot be opened")
            }
            val now = clock()
            val meta = PdfDocumentMeta(id, displayName(name), now, now, info.pageCount, info.formType)
            metaFile(id).writeText(json.encodeToString(meta))
            return meta
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw if (e is ImportException) e else ImportException(e.message ?: "import failed")
        }
    }

    fun markFilled(id: String) {
        val meta = get(id) ?: return
        metaFile(id).writeText(json.encodeToString(meta.copy(filled = true, updatedAt = clock())))
    }

    fun touch(id: String) {
        val meta = get(id) ?: return
        metaFile(id).writeText(json.encodeToString(meta.copy(updatedAt = clock())))
    }

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }

    /** Bytes used by one document, or by the whole module when [id] is null. */
    fun sizeBytes(id: String? = null): Long =
        (if (id == null) root else dir(id)).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Deletes every document and returns the bytes freed. */
    fun deleteAll(): Long {
        val freed = sizeBytes()
        root.listFiles().orEmpty().forEach { it.deleteRecursively() }
        return freed
    }

    companion object {
        /** Forms can be large scans. Bigger than this is refused, which keeps rendering and flattening within memory. */
        const val MAX_BYTES = 50L * 1024 * 1024

        /** A readable title from a file name: without the extension, never empty. */
        fun displayName(fileName: String?): String {
            val base = fileName?.substringAfterLast('/')?.trim().orEmpty()
            val noExt = if (base.endsWith(".pdf", ignoreCase = true)) base.dropLast(4) else base
            return noExt.trim().ifEmpty { "PDF" }
        }
    }
}
