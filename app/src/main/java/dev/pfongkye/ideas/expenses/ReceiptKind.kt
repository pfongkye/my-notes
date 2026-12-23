package dev.pfongkye.ideas.expenses

import java.io.File

/**
 * What a stored receipt file is. It comes from the extension, which [ReceiptStore] sets from the MIME type at import,
 * so no database column is needed. A name with another extension (all receipts before PDF and text were accepted)
 * is an image.
 */
enum class ReceiptKind {
    IMAGE,
    PDF,
    TEXT,
    ;

    companion object {
        fun ofName(name: String?): ReceiptKind = when (name?.substringAfterLast('.', "")?.lowercase()) {
            "pdf" -> PDF
            "txt" -> TEXT
            else -> IMAGE
        }

        fun of(file: File): ReceiptKind = ofName(file.name)
    }
}

/** The result of adding a receipt file: the stored name, or why it was refused (nothing is kept then). */
sealed interface ReceiptImport {
    data class Added(val name: String) : ReceiptImport

    data class Refused(val problem: ReceiptProblem) : ReceiptImport
}

/** The file types a receipt can have. */
object ReceiptTypes {
    /** The extension to store a file of [mime] with, or null when it cannot be a receipt: images, `pdf` and `txt` are accepted. */
    fun extensionOf(mime: String?): String? = when (dev.pfongkye.ideas.data.MediaFiles.kindOf(mime)) {
        dev.pfongkye.ideas.data.MediaKind.IMAGE, dev.pfongkye.ideas.data.MediaKind.PDF, dev.pfongkye.ideas.data.MediaKind.TEXT ->
            dev.pfongkye.ideas.data.MediaFiles.extensionOf(mime!!)
        else -> null
    }

    /** Whether [file] has a PDF header, see [dev.pfongkye.ideas.data.MediaFiles.looksLikePdf]. */
    fun startsLikePdf(file: File?): Boolean = file != null && try {
        file.inputStream().use { input ->
            val head = ByteArray(1024)
            dev.pfongkye.ideas.data.MediaFiles.looksLikePdf(head.copyOf(input.readNBytes(head, 0, head.size)))
        }
    } catch (e: java.io.IOException) {
        false
    }
}
