package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.pdf.PlatformPdfEngine
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** A receipt file that cannot be turned into text. [problem] is what the sheet tells the user. */
class ReceiptFileException(val problem: ReceiptProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/** Reads the text of a receipt that is a text file, on the device. */
object ReceiptText {
    /** At most this many bytes of a text file are read. A receipt is a few KB, so more is not a receipt. */
    const val MAX_BYTES = 200 * 1024

    /** Reads [file] and decodes it, see [decode]. */
    fun read(file: File): String {
        val bytes = try {
            file.inputStream().use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (out.size() <= MAX_BYTES) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        } catch (e: java.io.IOException) {
            throw ReceiptFileException(ReceiptProblem.DAMAGED, e)
        }
        return decode(bytes)
    }

    /**
     * The text of [bytes]: UTF-8 (a BOM is dropped), UTF-16 when a BOM says so, else Windows-1252 for files that are
     * not valid UTF-8. Data with NUL bytes, many control characters or many undefined characters is not text
     * ([ReceiptProblem.ENCODING]); a file with no visible character is [ReceiptProblem.NO_TEXT]. Input longer than
     * [MAX_BYTES] is cut there.
     */
    fun decode(bytes: ByteArray): String {
        val truncated = bytes.size > MAX_BYTES
        val data = if (truncated) bytes.copyOf(MAX_BYTES) else bytes
        val text = when {
            data.startsWith(0xEF, 0xBB, 0xBF) -> strictUtf8(data, 3, truncated) ?: throw ReceiptFileException(ReceiptProblem.ENCODING)
            data.startsWith(0xFF, 0xFE) -> String(data, 2, data.size - 2, Charsets.UTF_16LE)
            data.startsWith(0xFE, 0xFF) -> String(data, 2, data.size - 2, Charsets.UTF_16BE)
            data.take(4096).any { it == 0.toByte() } -> throw ReceiptFileException(ReceiptProblem.ENCODING)
            else -> strictUtf8(data, 0, truncated) ?: String(data, Charset.forName("windows-1252"))
        }
        if (!looksLikeText(text)) throw ReceiptFileException(ReceiptProblem.ENCODING)
        if (text.isBlank()) throw ReceiptFileException(ReceiptProblem.NO_TEXT)
        return text
    }

    private fun ByteArray.startsWith(vararg prefix: Int) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it].toByte() }

    /** Strict UTF-8 of [data] from [offset]; a cut multibyte character at the end of a truncated file is dropped. */
    private fun strictUtf8(data: ByteArray, offset: Int, truncated: Boolean): String? {
        for (cut in 0..(if (truncated) 3 else 0)) {
            try {
                val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                return decoder.decode(ByteBuffer.wrap(data, offset, data.size - offset - cut)).toString()
            } catch (e: CharacterCodingException) {
                continue
            }
        }
        return null
    }

    private fun looksLikeText(text: String): Boolean {
        if (text.isEmpty()) return true
        val bad = text.count { (it.isISOControl() && it != '\n' && it != '\r' && it != '\t') || it == '\uFFFD' }
        return bad * 20 <= text.length
    }
}

/** The pages of a receipt PDF, apart from `PdfRenderer` so that the analyser can be tested without it. */
interface ReceiptPdf : AutoCloseable {
    val pageCount: Int

    /** The text layer of [page], or empty for a scan or a device that cannot read it. */
    suspend fun text(page: Int): String

    /** Draws [page] white-backed into the JPEG file [dest], the longest edge being [maxEdgePx] pixels at most. */
    suspend fun renderJpeg(page: Int, maxEdgePx: Int, dest: File)
}

/**
 * [ReceiptPdf] on [PlatformPdfEngine]. Opening throws [SecurityException] for a password protected file and
 * [java.io.IOException] for a damaged one. The text layer exists from API 35 only (extension 13 of Android 14), otherwise
 * [text] is empty and the analyser renders the pages. Not verified on a device.
 */
class PlatformReceiptPdf(file: File) : ReceiptPdf {
    private val engine = PlatformPdfEngine(file)
    override val pageCount: Int get() = engine.pageCount

    override suspend fun text(page: Int): String = engine.runs(page).joinToString("\n") { it.text }

    override suspend fun renderJpeg(page: Int, maxEdgePx: Int, dest: File) {
        val size = engine.pageSize(page)
        val width = if (size.height > size.width) (maxEdgePx * size.width / size.height).toInt() else maxEdgePx
        val bitmap = engine.render(page, width.coerceAtLeast(1))
        try {
            dest.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() = engine.close()
}
