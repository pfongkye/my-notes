package dev.pfongkye.ideas.data

/** Maps between MIME types, media kinds and the file extensions used in `files/media/<captureId>/`. */
object MediaFiles {
    /**
     * Largest file copied into private storage. Same as the read limit (`ImageContentParser.MAX_INLINE_FILE_BYTES`),
     * which keeps the base64 request under the 20 MB inline cap of the providers.
     */
    const val MAX_IMPORT_BYTES = 14L * 1024 * 1024

    private val extensions = mapOf(
        "image/jpeg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "application/pdf" to "pdf",
        "text/plain" to "txt",
        "audio/mp4" to "m4a",
    )

    fun kindOf(mimeType: String?): MediaKind? = when {
        mimeType == null -> null
        mimeType == "application/pdf" -> MediaKind.PDF
        mimeType == "text/plain" -> MediaKind.TEXT
        mimeType in extensions && mimeType.startsWith("image/") -> MediaKind.IMAGE
        else -> null
    }

    fun extensionOf(mimeType: String): String? = extensions[mimeType]

    /** The MIME type of a stored media file, from its extension. */
    fun mimeOfFileName(name: String): String =
        extensions.entries.firstOrNull { it.value == name.substringAfterLast('.', "").lowercase() }?.key
            ?: "application/octet-stream"
}

/** An import was refused locally: unsupported type or file too large. Nothing was stored. */
class ImportException(message: String) : Exception(message)
