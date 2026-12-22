package dev.pfongkye.ideas.pdf

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The colors of the freehand pen. */
enum class PenColor(val argb: Int) {
    BLACK(0xFF101828.toInt()),
    BLUE(0xFF1A3FA8.toInt()),
    RED(0xFFC62828.toInt()),
}

/** The two widths of the freehand pen, in page points. */
enum class PenWidth(val points: Float) {
    THIN(1.2f),
    THICK(3f),
}

/** What the pen toolbar holds: the width and color of the next strokes, and whether a touch erases instead. */
data class PenSettings(
    val width: PenWidth = PenWidth.THIN,
    val color: PenColor = PenColor.BLACK,
    val eraser: Boolean = false,
)

/**
 * A freehand stroke. [points] is a flat list x0, y0, x1, y1, ... in page points (displayed page space, see
 * [PageGeometry]), so the stroke stays on the same spot of the page whatever the zoom or the rotation of the phone.
 * [width] is the line width in points. A stroke is placed by its points, so [x] and [y] are only the top left
 * corner of the points, and [size] is the width.
 */
@Serializable
@SerialName("pen")
data class PenStrokeItem(
    override val id: String,
    override val page: Int,
    val points: List<Float>,
    val color: PenColor = PenColor.BLACK,
    val width: Float = PenWidth.THIN.points,
) : OverlayItem {
    override val x: Float get() = (0 until points.size / 2).minOfOrNull { points[2 * it] } ?: 0f
    override val y: Float get() = (0 until points.size / 2).minOfOrNull { points[2 * it + 1] } ?: 0f
    override val size: Float get() = width

    override fun movedTo(x: Float, y: Float): PenStrokeItem {
        val dx = x - this.x
        val dy = y - this.y
        return copy(points = points.mapIndexed { i, v -> if (i % 2 == 0) v + dx else v + dy })
    }

    override fun withSize(size: Float) = copy(width = size.coerceIn(PenGeometry.MIN_WIDTH, PenGeometry.MAX_WIDTH))
}

/** Pure geometry of the pen: collecting points, bounds and the hit test of the eraser. */
object PenGeometry {
    const val MIN_WIDTH = 0.3f
    const val MAX_WIDTH = 24f

    /** A new sample closer than this to the previous one (in points) is dropped, to keep the file small. */
    const val MIN_STEP = 0.4f

    /** Half the width of a finger on the screen, in dp: the eraser reaches a stroke within this distance. */
    const val ERASER_RADIUS_DP = 24f

    /**
     * [points] with ([x], [y]) added, clamped to the page [size] and rounded to 0.1 pt. A point too close to the
     * last one is dropped, so the list is the same object when nothing was added.
     */
    fun withPoint(points: List<Float>, x: Float, y: Float, size: PageSize): List<Float> {
        if (!x.isFinite() || !y.isFinite()) return points
        val cx = round1(x.coerceIn(0f, size.width))
        val cy = round1(y.coerceIn(0f, size.height))
        if (points.size >= 2 && hypot(cx - points[points.size - 2], cy - points[points.size - 1]) < MIN_STEP) return points
        return points + cx + cy
    }

    private fun round1(v: Float) = (v * 10f).roundToInt() / 10f

    /** The area of a stroke including half its width, in page points. */
    fun bounds(stroke: PenStrokeItem): PageRect {
        val n = stroke.points.size / 2
        if (n == 0) return PageRect(0f, 0f, 0f, 0f)
        var l = Float.MAX_VALUE
        var t = Float.MAX_VALUE
        var r = -Float.MAX_VALUE
        var b = -Float.MAX_VALUE
        for (i in 0 until n) {
            l = min(l, stroke.points[2 * i]); r = max(r, stroke.points[2 * i])
            t = min(t, stroke.points[2 * i + 1]); b = max(b, stroke.points[2 * i + 1])
        }
        val h = stroke.width / 2
        return PageRect(l - h, t - h, r + h, b + h)
    }

    /** Distance from ([x], [y]) to the polyline of [points], or to the only point. Infinite for no points. */
    fun distance(points: List<Float>, x: Float, y: Float): Float {
        val n = points.size / 2
        if (n == 0) return Float.POSITIVE_INFINITY
        if (n == 1) return hypot(x - points[0], y - points[1])
        var best = Float.POSITIVE_INFINITY
        for (i in 0 until n - 1) {
            best = min(best, distanceToSegment(x, y, points[2 * i], points[2 * i + 1], points[2 * i + 2], points[2 * i + 3]))
        }
        return best
    }

    private fun distanceToSegment(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val lengthSquared = dx * dx + dy * dy
        if (lengthSquared == 0f) return hypot(px - ax, py - ay)
        val t = (((px - ax) * dx + (py - ay) * dy) / lengthSquared).coerceIn(0f, 1f)
        return hypot(px - (ax + t * dx), py - (ay + t * dy))
    }

    /** The tolerance of the eraser in page points at [pxPerPt] pixels per point and [density] pixels per dp. */
    fun eraserTolerance(pxPerPt: Float, density: Float): Float =
        if (pxPerPt <= 0f) 0f else ERASER_RADIUS_DP * density / pxPerPt

    /**
     * The topmost stroke of [page] whose line passes within [tolerance] points (plus half its width) of
     * ([x], [y]), or null. Later strokes are on top.
     */
    fun hitStroke(items: List<OverlayItem>, page: Int, x: Float, y: Float, tolerance: Float): PenStrokeItem? =
        items.lastOrNull {
            it is PenStrokeItem && it.page == page && distance(it.points, x, y) <= tolerance + it.width / 2
        } as PenStrokeItem?
}
