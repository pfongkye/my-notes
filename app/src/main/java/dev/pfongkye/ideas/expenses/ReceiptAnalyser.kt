package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageReader
import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

/** Why a receipt could not be read. The sheet shows one text per reason and leaves the form to the user. */
enum class ReceiptProblem {
    /** The step "Read images" is set to a provider without an API key. */
    NO_KEY,

    /** Cloud use is blocked ("on-device only") while the step is set to a provider. */
    BLOCKED,

    /** Set to on-device and no model that reads images is installed. */
    NO_MODEL,
    NETWORK,
    TOO_LARGE,
    UNSUPPORTED,

    /** A PDF that needs a password. */
    PASSWORD,

    /** A PDF or file that is damaged or cannot be opened. */
    DAMAGED,

    /** The file has no text, or the reader found none on the pages. */
    NO_TEXT,

    /** A text file in an encoding that gives no readable text. */
    ENCODING,
    OTHER,
}

sealed interface ReceiptOutcome {
    /** The text of the receipt was read. [draft] has the fields found, it may have none. [lines] are the products found, by a text model when one may be used, else offline. */
    data class Read(
        val draft: ExpenseDraft,
        val lines: List<ReceiptLine> = emptyList(),
        /** The sum check of [lines] against the total, or null when there was no total. The sheet shows the same check live. */
        val check: ReceiptCheckResult? = null,
        /** True when [lines] were read by a text model, false when by the offline parser. */
        val byAi: Boolean = false,
    ) : ReceiptOutcome

    data class Failed(val problem: ReceiptProblem) : ReceiptOutcome
}

/**
 * Reads a receipt (image, PDF or text file) with the image reader chosen in the providers settings (cloud or on-device, never a silent
 * fallback to the cloud, see [dev.pfongkye.ideas.ai.ProviderRegistry]) and turns its text into a draft with
 * [ReceiptTextParser]. Nothing is saved: the sheet fills the fields that the user did not touch.
 */
class ReceiptAnalyser(
    private val reader: () -> ImageReader,
    private val language: () -> String?,
    /** Where the rendered pages of a scanned PDF are written for the reader. They are deleted after the reading. */
    private val tempDir: File = File(System.getProperty("java.io.tmpdir") ?: "."),
    private val openPdf: (File) -> ReceiptPdf = ::PlatformReceiptPdf,
    /**
     * Reads the products with a text model. Null when the user has not chosen a model for this step: nothing leaves the
     * device then. A model that cannot run (no key, "on-device only", no model installed) leaves the offline lines.
     */
    private val lineExtractor: () -> ReceiptAiExtractor? = { null },
    /**
     * The products the user already has. They act as a cache: when every offline line is one of them and the lines add up
     * to the total, the text model (the slow step) is skipped. Their names also correct OCR misreadings of line names.
     */
    private val knownProducts: suspend () -> List<KnownProduct> = { emptyList() },
) {
    /**
     * A text file and a PDF with a text layer are parsed on the device without the image reader. Only a PDF without
     * text is rendered, page by page, and read by the reader of the providers settings.
     */
    suspend fun analyse(file: File, today: LocalDate, history: List<HistoryItem>, digits: Int, categories: List<ParserCategory>? = null): ReceiptOutcome {
        val text = try {
            when (ReceiptKind.of(file)) {
                ReceiptKind.TEXT -> ReceiptText.read(file)
                ReceiptKind.PDF -> pdfText(file)
                ReceiptKind.IMAGE -> readImage(reader(), file, mimeOf(file))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ReceiptFileException) {
            return ReceiptOutcome.Failed(e.problem)
        } catch (e: AiException) {
            return ReceiptOutcome.Failed(problemOf(e))
        } catch (e: Exception) {
            return ReceiptOutcome.Failed(ReceiptProblem.OTHER)
        }
        val draft = ReceiptTextParser.parse(text, today, history, digits, categories)
        val offline = ReceiptLineItems.parse(text, digits)
        val offlineCheck = draft.amountMinor?.let { ReceiptCheck.check(offline, it, text, digits) }
        val known = try {
            knownProducts()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
        if (offlineCheck != null && offlineCheck.ok && KnownLines.allKnown(offline, known)) {
            return ReceiptOutcome.Read(draft, KnownLines.correct(offline, known), offlineCheck)
        }
        val ai = try {
            lineExtractor()?.extract(text, digits, draft.amountMinor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return ReceiptOutcome.Read(draft, KnownLines.correct(offline, known), offlineCheck)
        val aiOk = ai.check?.ok != false
        // An offline reading that adds up beats a model reading that does not, or that is further off.
        if (!aiOk && offline.isNotEmpty() && offlineCheck != null && (offlineCheck.ok || (abs(offlineCheck.differenceMinor) <= abs(ai.check!!.differenceMinor) && offlineCheck.findings.size <= ai.check.findings.size))) {
            return ReceiptOutcome.Read(draft, KnownLines.correct(offline, known), offlineCheck)
        }
        val filled = draft.copy(
            amountMinor = draft.amountMinor ?: ai.receipt.totalMinor,
            title = draft.title ?: ai.receipt.merchant,
            date = draft.date ?: ai.receipt.date,
            // The model reading wins, the offline reading fills what it left out. The total of the draft is never replaced.
            payments = (ai.receipt.payments ?: ReceiptPayments()).filledFrom(draft.payments)
                .copy(totalMinor = draft.amountMinor ?: ai.receipt.totalMinor).takeUnless { it.isBlank },
            store = (ai.receipt.store ?: ReceiptStoreInfo()).filledFrom(draft.store)
                .copy(date = draft.date ?: ai.receipt.date).takeUnless { it.isBlank },
        )
        return ReceiptOutcome.Read(filled, ai.receipt.lines, ai.check, byAi = true)
    }

    private suspend fun readImage(imageReader: ImageReader, file: File, mime: String): String {
        return try {
            imageReader.read(file, mime, language())
        } catch (e: AiException.InvalidOutput) {
            // A model reply that is not valid is retried once, like in the capture pipeline.
            imageReader.read(file, mime, language())
        }.text
    }

    private suspend fun pdfText(file: File): String {
        val pdf = try {
            openPdf(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw ReceiptFileException(ReceiptProblem.PASSWORD, e)
        } catch (e: Exception) {
            throw ReceiptFileException(ReceiptProblem.DAMAGED, e)
        }
        pdf.use {
            if (pdf.pageCount <= 0) throw ReceiptFileException(ReceiptProblem.DAMAGED)
            val layer = (0 until minOf(pdf.pageCount, MAX_TEXT_PAGES)).map {
                try {
                    pdf.text(it)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ""
                }
            }.joinToString("\n")
            if (layer.count { c -> !c.isWhitespace() } >= MIN_TEXT_CHARS) return layer
            // A scan, or a device that cannot read the text layer: the pages go to the image reader.
            // The reader is asked for first, so that a missing key or "on-device only" fails before any rendering.
            val imageReader = reader()
            val scanned = (0 until minOf(pdf.pageCount, MAX_SCAN_PAGES)).map { scanPage(imageReader, pdf, it) }.joinToString("\n")
            if (scanned.isBlank()) throw ReceiptFileException(ReceiptProblem.NO_TEXT)
            return scanned
        }
    }

    private suspend fun scanPage(imageReader: ImageReader, pdf: ReceiptPdf, page: Int): String {
        tempDir.mkdirs()
        val jpeg = File.createTempFile("receipt-page", ".jpg", tempDir)
        try {
            try {
                pdf.renderJpeg(page, MAX_EDGE_PX, jpeg)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw ReceiptFileException(ReceiptProblem.DAMAGED, e)
            }
            return readImage(imageReader, jpeg, "image/jpeg")
        } finally {
            jpeg.delete()
        }
    }

    companion object {
        /** Pages whose text layer is read. */
        const val MAX_TEXT_PAGES = 5

        /** Pages of a scanned PDF sent to the image reader. */
        const val MAX_SCAN_PAGES = 3

        /** Longest edge in pixels of a rendered page. */
        const val MAX_EDGE_PX = 1600

        /** Fewer visible characters than this in the text layer count as a scan. */
        const val MIN_TEXT_CHARS = 20

        fun problemOf(e: AiException): ReceiptProblem = when (e) {
            is AiException.MissingApiKey -> ReceiptProblem.NO_KEY
            is AiException.CloudBlocked -> ReceiptProblem.BLOCKED
            is AiException.ModelNotInstalled, is AiException.OnDeviceVisionUnavailable -> ReceiptProblem.NO_MODEL
            is AiException.Network -> ReceiptProblem.NETWORK
            is AiException.Http -> if (e.code == 401 || e.code == 403) ReceiptProblem.NO_KEY else ReceiptProblem.NETWORK
            is AiException.FileTooLarge -> ReceiptProblem.TOO_LARGE
            is AiException.UnsupportedFile -> ReceiptProblem.UNSUPPORTED
            else -> ReceiptProblem.OTHER
        }

        fun mimeOf(file: File): String = when (file.extension.lowercase()) {
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            else -> "image/jpeg"
        }
    }
}
