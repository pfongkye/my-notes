package dev.pfongkye.ideas.data

/** One picked or shared item before it is copied: where it is, what the provider said it is, and its size if known. */
data class ImportCandidate<T>(val item: T, val mimeType: String?, val sizeBytes: Long?)

/** What to import. [skipped] counts items left out because of type, size or the item limit. */
data class ImportPlan<T>(val items: List<T>, val text: String?, val skipped: Int) {
    val isEmpty: Boolean get() = items.isEmpty() && text == null
}

const val MAX_IMPORT_ITEMS = 20

/**
 * Filters picked or shared items down to what can be imported: images, PDFs and plain text files
 * of at most [MediaFiles.MAX_IMPORT_BYTES], at most [MAX_IMPORT_ITEMS] of them.
 * A shared [text] (EXTRA_TEXT) is kept only when no item was offered, because apps often send a
 * link or caption next to a picture and that text is not the idea.
 */
fun <T> planImport(candidates: List<ImportCandidate<T>>, text: String? = null): ImportPlan<T> {
    val supported = candidates.filter {
        MediaFiles.kindOf(it.mimeType) != null && (it.sizeBytes == null || it.sizeBytes <= MediaFiles.MAX_IMPORT_BYTES)
    }
    val accepted = supported.take(MAX_IMPORT_ITEMS)
    val keptText = if (candidates.isEmpty()) text?.trim()?.takeIf { it.isNotEmpty() } else null
    return ImportPlan(accepted.map { it.item }, keptText, candidates.size - accepted.size)
}

/** Reads the MIME type and size of each content URI, for [planImport]. Cheap metadata queries only. */
fun importCandidates(context: android.content.Context, uris: List<android.net.Uri>): List<ImportCandidate<android.net.Uri>> =
    uris.map { uri ->
        val size = try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        } catch (e: Exception) {
            null
        }
        ImportCandidate(uri, MediaFiles.resolveMime(context, uri), size)
    }
