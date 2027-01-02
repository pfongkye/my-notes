package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.ImageContentParser
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.data.MediaFiles
import java.io.File

/** Limits of the extraction step. */
object IngestLimits {
    /** A source of more than this many pages is read in part. The worked cost estimate of docs/learn.md section 14 is 50 pages. */
    const val MAX_PDF_PAGES = 50

    /** On a device model a page is a model call of tens of seconds, so a scan is read in part (see `ImageSizing`). */
    const val MAX_SCAN_PAGES_ON_DEVICE = 6

    /** About 25,000 input tokens, the sample document of the cost estimate. Longer text is cut and the preview says so. */
    const val MAX_TEXT_CHARS = 100_000

    const val MAX_FILE_BYTES = MediaFiles.MAX_IMPORT_BYTES

    /** A page whose text layer has fewer characters is treated as a scan. */
    const val MIN_TEXT_LAYER_CHARS = 40

    const val MAX_IMAGES = 20
}

/** Thrown by [Extractors] for a file it cannot read. The service turns it into a failed step. */
class ExtractionFailed(val error: IngestError) : Exception(error.name)

/** What extraction produced, before any card exists. */
data class ExtractedDocument(
    val type: SourceType,
    val title: String,
    /** The URL of a page, or the file name. */
    val uri: String,
    val language: String?,
    /** Cleaned text with `#` headings. */
    val text: String,
    val metadata: PageMetadata = PageMetadata(),
    val pagesTotal: Int = 0,
    val pagesRead: Int = 0,
    /** True when the text was cut at [IngestLimits.MAX_TEXT_CHARS]. */
    val textCut: Boolean = false,
)

/** The pages of a PDF, as `PdfEngine` gives them. [EnginePdfPages] is the implementation for the device. */
interface PdfPages {
    val pageCount: Int

    /** The text layer of [page] (0-based). Empty on a scan, and on Android 14 where the platform has no text layer. */
    suspend fun text(page: Int): String

    /** The page rendered as a JPEG file for the document reading step. The caller deletes the file. */
    suspend fun renderJpeg(page: Int): File
}

/** The first pass over a PDF: the pages that have a text layer and the ones that need the reading step. */
class PdfTextPass(val texts: Map<Int, String>, val scanned: List<Int>, val pagesTotal: Int, val pagesConsidered: Int)

object Extractors {
    fun fromText(text: String, title: String?, uri: String = "text"): ExtractedDocument {
        val clean = TextCleaner.clean(text)
        val (cut, wasCut) = cap(clean)
        return ExtractedDocument(
            type = SourceType.TEXT,
            title = title?.takeIf { it.isNotBlank() } ?: firstLine(cut),
            uri = uri,
            language = LanguageGuess.guess(cut),
            text = cut,
            textCut = wasCut,
        )
    }

    fun fromPage(url: String, page: ExtractedPage): ExtractedDocument {
        val (cut, wasCut) = cap(page.text)
        return ExtractedDocument(SourceType.URL, page.title ?: url, url, page.language, cut, page.metadata, textCut = wasCut)
    }

    /** Looks at the text layer of every page up to [IngestLimits.MAX_PDF_PAGES]. Reads nothing with a model. */
    suspend fun pdfTextPass(pages: PdfPages): PdfTextPass {
        val considered = minOf(pages.pageCount, IngestLimits.MAX_PDF_PAGES)
        val texts = LinkedHashMap<Int, String>()
        val scanned = mutableListOf<Int>()
        for (page in 0 until considered) {
            val text = try {
                pages.text(page)
            } catch (_: Exception) {
                ""
            }
            if (text.trim().length >= IngestLimits.MIN_TEXT_LAYER_CHARS) texts[page] = text else scanned += page
        }
        return PdfTextPass(texts, scanned, pages.pageCount, considered)
    }

    /**
     * Finishes a PDF. Pages of [pass] that are scans are read with [reader] up to [maxScanPages]. Without a reader they
     * are left out. Page text joins in page order.
     */
    suspend fun pdfDocument(
        name: String,
        pages: PdfPages,
        pass: PdfTextPass,
        reader: ImageReader?,
        maxScanPages: Int,
        language: String?,
    ): ExtractedDocument {
        val byPage = LinkedHashMap(pass.texts)
        if (reader != null) {
            for (page in pass.scanned.take(maxScanPages)) {
                val file = pages.renderJpeg(page)
                try {
                    byPage[page] = reader.read(file, "image/jpeg", language).text
                } finally {
                    file.delete()
                }
            }
        }
        val joined = byPage.toSortedMap().values.joinToString("\n\n")
        val (cut, wasCut) = cap(TextCleaner.clean(joined))
        return ExtractedDocument(
            type = SourceType.PDF,
            title = name.removeSuffix(".pdf").removeSuffix(".PDF").ifBlank { "PDF" },
            uri = name,
            language = LanguageGuess.guess(cut),
            text = cut,
            pagesTotal = pass.pagesTotal,
            pagesRead = byPage.size,
            textCut = wasCut,
        )
    }

    /** Reads image files (pages of a scan, in order) with the document reading step. */
    suspend fun imageDocument(name: String, files: List<Pair<File, String>>, reader: ImageReader, language: String?): ExtractedDocument {
        val texts = mutableListOf<String>()
        for ((file, mime) in files.take(IngestLimits.MAX_IMAGES)) {
            if (file.length() > ImageContentParser.MAX_INLINE_FILE_BYTES) throw ExtractionFailed(IngestError.FILE_TOO_LARGE)
            texts += reader.read(file, mime, language).text
        }
        val (cut, wasCut) = cap(TextCleaner.clean(texts.joinToString("\n\n")))
        return ExtractedDocument(
            type = SourceType.IMAGE,
            title = name.ifBlank { firstLine(cut) },
            uri = name,
            language = LanguageGuess.guess(cut),
            text = cut,
            pagesTotal = files.size,
            pagesRead = files.size.coerceAtMost(IngestLimits.MAX_IMAGES),
            textCut = wasCut,
        )
    }

    private fun cap(text: String): Pair<String, Boolean> =
        if (text.length <= IngestLimits.MAX_TEXT_CHARS) text to false else text.take(IngestLimits.MAX_TEXT_CHARS).substringBeforeLast('\n') to true

    private fun firstLine(text: String): String =
        text.lineSequence().map { it.trimStart('#', ' ') }.firstOrNull { it.isNotBlank() }?.take(80).orEmpty().ifBlank { "Text" }
}
