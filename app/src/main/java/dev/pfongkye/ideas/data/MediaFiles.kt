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

    private val aliases = mapOf(
        "application/x-pdf" to "application/pdf",
        "application/acrobat" to "application/pdf",
        "applications/vnd.pdf" to "application/pdf",
        "text/pdf" to "application/pdf",
        "text/x-pdf" to "application/pdf",
        "image/jpg" to "image/jpeg",
        "image/pjpeg" to "image/jpeg",
        "image/x-png" to "image/png",
    )
    private val extensionAliases = mapOf("jpeg" to "image/jpeg", "text" to "text/plain")
    private val genericTypes = setOf("application/octet-stream", "binary/octet-stream", "application/download", "*/*")

    /**
     * The supported MIME type that a provider's [reported] type and file [name] stand for, or [reported]
     * unchanged when neither maps to one. Providers report PDFs as `application/x-pdf`, or as
     * `application/octet-stream` or nothing at all with only the `.pdf` of the name to go on.
     * A specific type that is not a known alias (for example `image/gif`) is never overridden by the name.
     */
    fun canonicalMime(reported: String?, name: String?): String? {
        val type = reported?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (type != null) {
            val known = aliases[type] ?: type
            if (known in extensions || type !in genericTypes) return known
        }
        val ext = name?.substringAfterLast('.', "")?.trim()?.lowercase().orEmpty()
        return extensionAliases[ext] ?: extensions.entries.firstOrNull { it.value == ext }?.key ?: type
    }

    /** Whether [head] (the first bytes of a file) starts like a PDF. Readers accept the header within the first 1024 bytes. */
    fun looksLikePdf(head: ByteArray): Boolean = String(head, Charsets.ISO_8859_1).contains("%PDF-")

    /** The display name a provider gives [uri], or the last path segment. */
    fun displayName(context: android.content.Context, uri: android.net.Uri): String? {
        val name = try {
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
        return name ?: uri.lastPathSegment
    }

    /**
     * The MIME type of [uri] for import: the provider's type, mapped through [canonicalMime] with the
     * display name. When that is still not supported, a file that starts with `%PDF-` counts as a PDF,
     * because some providers give neither a usable type nor a name with an extension.
     */
    fun resolveMime(context: android.content.Context, uri: android.net.Uri): String? {
        val reported = try {
            context.contentResolver.getType(uri)
        } catch (e: Exception) {
            null
        }
        val resolved = canonicalMime(reported, displayName(context, uri))
        if (kindOf(resolved) != null || (resolved != null && resolved !in genericTypes)) return resolved
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val head = ByteArray(1024)
                val n = input.readNBytes(head, 0, head.size)
                if (looksLikePdf(head.copyOf(n))) "application/pdf" else resolved
            } ?: resolved
        } catch (e: Exception) {
            resolved
        }
    }

    /** The MIME type of a stored media file, from its extension. */
    fun mimeOfFileName(name: String): String =
        extensions.entries.firstOrNull { it.value == name.substringAfterLast('.', "").lowercase() }?.key
            ?: "application/octet-stream"
}

/** An import was refused locally: unsupported type or file too large. Nothing was stored. */
class ImportException(message: String) : Exception(message)
