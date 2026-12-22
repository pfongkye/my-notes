package dev.pfongkye.ideas.pdf

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

/**
 * A saved signature or initials. Every stroke is a flat list of x, y pairs inside the unit box: x runs 0..1 over the
 * width and y runs 0..1 over the height of the drawing, whose proportions are [aspect] (width divided by height).
 * Plain numbers, so the drawing is shown and exported with `android.graphics` and never needs Ink.
 *
 * Signatures are sensitive. They live in their own folder (see [SignatureStore]) and never in `overlay.json`.
 */
@Serializable
data class Signature(
    val id: String,
    val name: String,
    val aspect: Float,
    val strokes: List<List<Float>>,
    val createdAt: Long = 0L,
)

/** Where the preview and the export read signatures from. Replaceable so tests use fakes. */
fun interface SignatureSource {
    fun get(id: String): Signature?

    companion object {
        val None = SignatureSource { null }
    }
}

/** Raised by the export when an item points to a signature that is no longer stored. */
class MissingSignatureException(val names: List<String>) :
    Exception("Missing signature: ${names.joinToString()}")

/** A drawing normalized to the unit box, ready to be stored. */
class NormalizedSignature(val aspect: Float, val strokes: List<List<Float>>)

/** The pure geometry of signatures: from pad units to stored points, placement, and resizing with a locked aspect ratio. */
object SignatureGeometry {
    /** Empty room kept around the drawing, as a share of its longest side, so round caps are not cut. */
    const val MARGIN = 0.04f
    const val MIN_ASPECT = 0.2f
    const val MAX_ASPECT = 8f
    const val MIN_WIDTH = 30f
    const val MAX_WIDTH = 400f
    const val DEFAULT_WIDTH = 140f

    /** The ink of a signature in page points, as a share of its width. */
    const val STROKE_SHARE = 0.012f
    const val MIN_STROKE_PTS = 0.9f

    /**
     * The one conversion from the pad to storage. [strokesDp] are points in the pad's world units (dp, as Ink reports
     * them when the pointer transform divides by the screen density). The result does not depend on the density or the
     * size of the pad: the points are scaled to the unit box of their own bounding box plus [MARGIN].
     * Returns null when there is no point.
     */
    fun normalize(strokesDp: List<List<Pt>>): NormalizedSignature? {
        val points = strokesDp.filter { it.isNotEmpty() }
        if (points.isEmpty()) return null
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        points.forEach { stroke ->
            stroke.forEach {
                left = min(left, it.x); right = max(right, it.x)
                top = min(top, it.y); bottom = max(bottom, it.y)
            }
        }
        var w = max(right - left, 1f)
        var h = max(bottom - top, 1f)
        val margin = max(w, h) * MARGIN
        // A flat scribble or a dot still gets a usable box, which keeps the aspect ratio inside its limits.
        val minW = h * MIN_ASPECT
        val minH = w * MIN_ASPECT
        val cx = (left + right) / 2
        val cy = (top + bottom) / 2
        w = max(w, minW) + 2 * margin
        h = max(h, minH) + 2 * margin
        val x0 = cx - w / 2
        val y0 = cy - h / 2
        val strokes = points.map { stroke -> stroke.flatMap { listOf((it.x - x0) / w, (it.y - y0) / h) } }
        return NormalizedSignature((w / h).coerceIn(MIN_ASPECT, MAX_ASPECT), strokes)
    }

    fun heightFor(width: Float, aspect: Float): Float = width / aspect

    /** Width of a new signature, so that it is not taller than [maxHeight] points. */
    fun defaultWidth(aspect: Float, maxHeight: Float = 60f): Float = min(DEFAULT_WIDTH, maxHeight * aspect).coerceIn(MIN_WIDTH, MAX_WIDTH)

    /**
     * Where a new item of [width] by [height] goes when the user taps ([tapX], [tapY]): centered on the tap and kept
     * inside the page.
     */
    fun place(tapX: Float, tapY: Float, width: Float, height: Float, page: PageSize): Pt = Pt(
        (tapX - width / 2).coerceIn(0f, max(0f, page.width - width)),
        (tapY - height / 2).coerceIn(0f, max(0f, page.height - height)),
    )

    /** New width when the bottom right handle moves by ([dx], [dy]) points. The two axes are blended so the ratio stays locked. */
    fun widthAfterHandleDrag(width: Float, aspect: Float, dx: Float, dy: Float): Float =
        (width + (dx + dy * aspect) / 2).coerceIn(MIN_WIDTH, MAX_WIDTH)

    /** [item] scaled by [factor] around its center (a pinch). The aspect ratio does not change. */
    fun scaledAboutCenter(item: SignatureItem, factor: Float): SignatureItem {
        if (!factor.isFinite() || factor <= 0f) return item
        val width = (item.size * factor).coerceIn(MIN_WIDTH, MAX_WIDTH)
        val cx = item.x + item.size / 2
        val cy = item.y + heightFor(item.size, item.aspect) / 2
        return item.copy(x = cx - width / 2, y = cy - heightFor(width, item.aspect) / 2, size = width)
    }

    /** [item] resized to [width] keeping its top left corner. */
    fun resizedFromCorner(item: SignatureItem, width: Float): SignatureItem =
        item.copy(size = width.coerceIn(MIN_WIDTH, MAX_WIDTH))

    /** True when ([x], [y]) is on the resize handle at the bottom right corner of [item]. [radiusDp] is the touch radius. */
    fun hitsHandle(item: SignatureItem, x: Float, y: Float, pxPerPt: Float, density: Float, radiusDp: Float = 24f): Boolean {
        if (pxPerPt <= 0f) return false
        val r = radiusDp * density / pxPerPt
        val cx = item.x + item.size
        val cy = item.y + heightFor(item.size, item.aspect)
        return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
    }

    /** The first free name among [candidates] (for example "Signature", "Paraphe"), else the first one with a number. */
    fun suggestName(existing: List<String>, candidates: List<String>): String {
        val taken = existing.map { it.trim().lowercase() }.toSet()
        candidates.firstOrNull { it.lowercase() !in taken }?.let { return it }
        val base = candidates.first()
        var n = 2
        while ("$base $n".lowercase() in taken) n++
        return "$base $n"
    }
}
