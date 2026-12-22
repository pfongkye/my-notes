package dev.pfongkye.ideas.pdf

/** A point in page points. */
data class Pt(val x: Float, val y: Float)

/**
 * The geometry of one page: its crop box in PDF user space (origin bottom left, y up) and its /Rotate entry.
 * The app works in the displayed space: origin at the top left, y down, after rotation, as `PdfRenderer` reports
 * sizes and widget rectangles. These conversions link the two, for any code that needs user-space coordinates.
 */
data class PageGeometry(
    val boxLeft: Float,
    val boxBottom: Float,
    val boxWidth: Float,
    val boxHeight: Float,
    /** The /Rotate of the page: 0, 90, 180 or 270, clockwise. */
    val rotation: Int,
) {
    init {
        require(rotation in setOf(0, 90, 180, 270)) { "rotation must be a multiple of 90 in 0..270" }
    }

    private val turned: Boolean get() = rotation == 90 || rotation == 270
    val displayWidth: Float get() = if (turned) boxHeight else boxWidth
    val displayHeight: Float get() = if (turned) boxWidth else boxHeight

    /** User space (absolute, y up) to displayed space (top left origin). */
    fun userToDisplay(p: Pt): Pt {
        val u = p.x - boxLeft
        val v = p.y - boxBottom
        return when (rotation) {
            0 -> Pt(u, boxHeight - v)
            90 -> Pt(v, u)
            180 -> Pt(boxWidth - u, v)
            else -> Pt(boxHeight - v, boxWidth - u)
        }
    }

    fun displayToUser(p: Pt): Pt {
        val (u, v) = when (rotation) {
            0 -> Pair(p.x, boxHeight - p.y)
            90 -> Pair(p.y, p.x)
            180 -> Pair(boxWidth - p.x, p.y)
            else -> Pair(boxWidth - p.y, boxHeight - p.x)
        }
        return Pt(u + boxLeft, v + boxBottom)
    }
}

/** Page points to pixels and back for a page drawn [widthPx] wide, which already includes any zoom. */
class ViewTransform(pageWidthPts: Float, val widthPx: Float) {
    val scale: Float = widthPx / pageWidthPts
    fun toPx(p: Pt) = Pt(p.x * scale, p.y * scale)
    fun toPoints(px: Pt) = Pt(px.x / scale, px.y / scale)
}
