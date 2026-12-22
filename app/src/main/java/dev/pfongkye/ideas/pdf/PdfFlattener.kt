package dev.pfongkye.ideas.pdf

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import java.io.File
import kotlin.math.roundToInt

/**
 * Writes a PDF where each page of [PdfEngine] is drawn as a picture with the overlay items on top.
 *
 * Why: `PdfRenderer` can edit form fields but cannot add free text to a page before page annotations (API 36.1 or
 * extension 18, not on every phone). Drawing into a new `PdfDocument` works on every supported Android version.
 * Trade-offs: the text of the original pages is no longer selectable, and the file is larger (one picture per page
 * at [DPI]). The original file is never touched. See docs/decisions.md.
 */
object PdfFlattener {
    /** Resolution of the pictures. 150 dpi keeps small print readable without making the file huge. */
    const val DPI = 150

    /** Pixel width of the picture of a page [pageWidthPts] points wide. */
    fun renderWidthPx(pageWidthPts: Float, dpi: Int = DPI): Int = (pageWidthPts / 72f * dpi).roundToInt().coerceAtLeast(1)

    /** The size of the output page in whole points, as `PdfDocument` needs. */
    fun outputPageSize(size: PageSize): Pair<Int, Int> =
        size.width.roundToInt().coerceAtLeast(1) to size.height.roundToInt().coerceAtLeast(1)

    /**
     * Draws page [index] of [source] on [canvas] (the size of [outputPageSize]) with its [items] on top. Strict about
     * signatures: a missing one throws [MissingSignatureException] and is never drawn as the preview placeholder.
     */
    suspend fun drawPage(source: PdfEngine, index: Int, items: List<OverlayItem>, canvas: Canvas, dpi: Int, signatures: SignatureSource) {
        val size = source.pageSize(index)
        val (w, h) = outputPageSize(size)
        val bitmap = source.render(index, renderWidthPx(size.width, dpi))
        canvas.drawBitmap(bitmap, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        bitmap.recycle()
        OverlayPainter.draw(canvas, items.filter { it.page == index }, scale = w / size.width, signatures = signatures, strict = true)
    }

    suspend fun flatten(source: PdfEngine, items: List<OverlayItem>, dest: File, dpi: Int = DPI, signatures: SignatureSource = SignatureSource.None) {
        val document = PdfDocument()
        try {
            for (index in 0 until source.pageCount) {
                val size = source.pageSize(index)
                val (w, h) = outputPageSize(size)
                val page = document.startPage(PdfDocument.PageInfo.Builder(w, h, index + 1).create())
                drawPage(source, index, items, page.canvas, dpi, signatures)
                document.finishPage(page)
            }
            dest.parentFile?.mkdirs()
            dest.outputStream().use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }
}
