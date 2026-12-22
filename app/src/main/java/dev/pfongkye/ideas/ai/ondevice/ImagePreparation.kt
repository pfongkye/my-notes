package dev.pfongkye.ideas.ai.ondevice

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.os.ParcelFileDescriptor
import dev.pfongkye.ideas.ai.AiException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * Pure size and page decisions for on-device image reading.
 *
 * Why 1024: the Google AI Edge Gallery resizes every picture to fit 1024 px before it goes to a Gemma
 * model, and LiteRT-LM maps each picture to a fixed visual token budget whatever its size (Gemma 4: the
 * model's max patches divided by the squared pooling kernel, 280 tokens for the usual 2520 patches and
 * pooling of 3; Gemma 3n: 256). Pixels beyond what the vision encoder takes only cost decode time and memory.
 */
object ImageSizing {
    const val MAX_EDGE_PX = 1024

    /** A page costs one model call of tens of seconds, so a long PDF is read only in part. */
    const val MAX_PDF_PAGES = 6

    /** The page counts offered in Settings. The last one is the default. */
    val PDF_PAGE_CHOICES = listOf(1, 3, MAX_PDF_PAGES)

    /** The size that fits [width] x [height] within [maxEdge] on the long side, keeping the aspect ratio. Never below 1 px. */
    fun fit(width: Int, height: Int, maxEdge: Int = MAX_EDGE_PX, allowUpscale: Boolean = false): Pair<Int, Int> {
        require(width > 0 && height > 0 && maxEdge > 0) { "sizes must be positive" }
        val longEdge = maxOf(width, height)
        if (longEdge <= maxEdge && !allowUpscale) return width to height
        val scale = maxEdge.toDouble() / longEdge
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }

    /** The largest power of two that [BitmapFactory] can subsample by while both sides stay at or above [maxEdge]. */
    fun sampleSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE_PX): Int {
        var sample = 1
        while (width / (sample * 2) >= maxEdge && height / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }
}

/** Which pages of a document are read. */
data class PagePlan(val read: Int, val total: Int) {
    val skipped: Int get() = total - read

    /** A line for the reader's text so the user sees that pages were left out, or null when all were read. */
    fun note(): String? =
        if (skipped <= 0) null
        else "[Pages ${read + 1} to $total of $total were not read: the on-device reader reads the first $read pages only.]"

    companion object {
        fun of(totalPages: Int, maxPages: Int = ImageSizing.MAX_PDF_PAGES) = PagePlan(minOf(totalPages, maxPages), totalPages)
    }
}

/** Encoded images (PNG) ready for the model, one per page read, and the page count of the source. */
class PreparedImages(
    val pages: List<ByteArray>,
    val plan: PagePlan,
    /** The 1-based number of each entry of [pages], so a page that could not be rendered leaves a gap. */
    val pageNumbers: List<Int> = pages.indices.map { it + 1 },
) {
    /** Pages inside the plan that could not be rendered. */
    val unrenderable: List<Int> get() = (1..plan.read).filter { it !in pageNumbers }
}

/** The line added to the text of a document for a page that could not be read, in the capture language. Kept word for word by the condensing step. */
object PageNotice {
    fun unreadable(page: Int, lang: String?): String =
        if (lang?.lowercase()?.startsWith("fr") == true) "[La page $page n'a pas pu être lue.]"
        else "[Page $page could not be read.]"
}

/** Turns an image file or a PDF into downscaled PNG pages. Android only, so tests use a fake. */
fun interface ImagePreparer {
    /** Blocking. Reads at most [maxPages] pages of a PDF. Throws [AiException.UnsupportedFile] when the file cannot be decoded. */
    fun prepare(file: File, mimeType: String, maxPages: Int): PreparedImages
}

/** Uses [BitmapFactory] and the platform [PdfRenderer], with no extra library. */
class AndroidImagePreparer : ImagePreparer {
    override fun prepare(file: File, mimeType: String, maxPages: Int): PreparedImages =
        if (mimeType == "application/pdf") preparePdf(file, maxPages) else prepareImage(file, mimeType)

    private fun prepareImage(file: File, mimeType: String): PreparedImages {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw AiException.UnsupportedFile(mimeType)
        val options = BitmapFactory.Options().apply { inSampleSize = ImageSizing.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = BitmapFactory.decodeFile(file.path, options) ?: throw AiException.UnsupportedFile(mimeType)
        val upright = rotated(decoded, orientation(file))
        val (w, h) = ImageSizing.fit(upright.width, upright.height)
        val scaled = if (w == upright.width && h == upright.height) upright else Bitmap.createScaledBitmap(upright, w, h, true)
        return PreparedImages(listOf(png(onWhite(scaled))), PagePlan(1, 1))
    }

    private fun preparePdf(file: File, maxPages: Int): PreparedImages {
        try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val plan = PagePlan.of(renderer.pageCount, maxPages)
                    val numbers = mutableListOf<Int>()
                    val pages = mutableListOf<ByteArray>()
                    for (index in 0 until plan.read) {
                        // One bad page does not cost the others.
                        val bytes = try {
                            renderer.openPage(index).use { page ->
                                val (w, h) = ImageSizing.fit(page.width, page.height, allowUpscale = true)
                                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                png(bitmap)
                            }
                        } catch (e: RuntimeException) {
                            null
                        }
                        if (bytes != null) {
                            numbers += index + 1
                            pages += bytes
                        }
                    }
                    if (pages.isEmpty()) throw AiException.UnsupportedFile("application/pdf")
                    return PreparedImages(pages, plan, numbers)
                }
            }
        } catch (e: IOException) {
            throw AiException.UnsupportedFile("application/pdf")
        } catch (e: SecurityException) {
            // A password-protected PDF.
            throw AiException.UnsupportedFile("application/pdf")
        }
    }

    private fun orientation(file: File): Int = try {
        ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun rotated(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    /** A transparent drawing would turn black in the model's decoder, so it is drawn on white. */
    private fun onWhite(bitmap: Bitmap): Bitmap {
        if (!bitmap.hasAlpha()) return bitmap
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return out
    }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { out ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }
}
