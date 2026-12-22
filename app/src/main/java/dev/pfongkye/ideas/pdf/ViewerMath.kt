package dev.pfongkye.ideas.pdf

import kotlin.math.hypot
import kotlin.math.max

/**
 * Pure logic of the page viewer: gesture classification, finger-sized hit testing, zoom and pan, page and scroll
 * offsets, and the default text size. No Android types, so every function is tested on the JVM.
 *
 * Coordinates: the viewer shows the pages in one column, each page [viewportW] times zoom wide. A point of the
 * document is at "absolute y" pixels from the top of the first page (gaps included). The horizontal pan is the x of
 * the left edge of the pages in viewer pixels, so it is 0 at fit width and between `viewportW * (1 - zoom)` and 0
 * when zoomed in.
 */
object ViewerMath {
    const val MIN_ZOOM = 1f
    const val MAX_ZOOM = 4f

    /** The zoom a double tap goes to from fit width. */
    const val DOUBLE_TAP_ZOOM = 2.5f

    /** The smallest size of anything the finger must hit. */
    const val MIN_TOUCH_DP = 48f

    /** What a one-finger gesture turned out to be. [PENDING] means the finger has not moved past the touch slop yet. */
    enum class Gesture { PENDING, TAP, DRAG_ITEM, SCROLL }

    /**
     * Classifies a one-finger gesture from the total movement since the finger went down. Movement up to [slop]
     * (inclusive) is still a tap candidate. Beyond it the gesture is a drag of the selected item when it started on
     * that item or its handles, and a scroll of the document otherwise, whatever mode or tool is active.
     */
    fun classify(dx: Float, dy: Float, slop: Float, startedOnSelected: Boolean, released: Boolean): Gesture {
        val moved = hypot(dx, dy) > slop
        return when {
            moved -> if (startedOnSelected) Gesture.DRAG_ITEM else Gesture.SCROLL
            released -> Gesture.TAP
            else -> Gesture.PENDING
        }
    }

    /** What the fingers do while the pen is armed. */
    enum class PenRole { DRAW, NAVIGATE }

    /**
     * One finger draws, two fingers scroll and zoom. Once a second finger has touched, the gesture stays
     * [PenRole.NAVIGATE] until every finger is up ([navigating]), so lifting one finger of a pinch does not start a
     * stroke with the finger left.
     */
    fun penRole(pressedCount: Int, navigating: Boolean): PenRole =
        if (navigating || pressedCount >= 2) PenRole.NAVIGATE else PenRole.DRAW

    // Screen to page

    /** A place on a page: the page, the point in page points and the pixels per page point there. */
    data class PageHit(val page: Int, val x: Float, val y: Float, val pxPerPt: Float)

    /**
     * The page and page point under the viewer pixel ([sx], [sy]) for the current zoom, pan and scroll in [view], or
     * null in a gap between pages or outside them. [sizes] are the displayed sizes of the pages (after /Rotate, see
     * `PageGeometry`), so a rotated page needs no special case: the pixel position follows the displayed size.
     */
    fun screenToPage(sizes: List<PageSize>, viewportW: Float, gap: Float, view: View, sx: Float, sy: Float): PageHit? {
        if (sizes.isEmpty() || viewportW <= 0f) return null
        val heights = pageHeights(sizes, viewportW, view.zoom)
        val at = locate(view.scrollY + sy, heights, gap)
        val k = pxPerPoint(viewportW, view.zoom, sizes[at.page].width)
        if (k <= 0f || at.offset < 0f || at.offset > heights[at.page]) return null
        val px = sx - view.panX
        if (px < 0f || px > viewportW * view.zoom) return null
        return PageHit(at.page, px / k, at.offset / k, k)
    }

    /** The point of [page] under the viewer pixel, even when the pixel is outside the page. For a stroke that started on it. */
    fun screenToPagePoint(sizes: List<PageSize>, viewportW: Float, gap: Float, view: View, page: Int, sx: Float, sy: Float): PageHit? {
        if (page !in sizes.indices || viewportW <= 0f) return null
        val heights = pageHeights(sizes, viewportW, view.zoom)
        val k = pxPerPoint(viewportW, view.zoom, sizes[page].width)
        if (k <= 0f) return null
        val offset = view.scrollY + sy - absoluteY(page, 0f, heights, gap)
        return PageHit(page, (sx - view.panX) / k, offset / k, k)
    }

    /** The inverse of [screenToPagePoint]: the viewer pixel of the point ([x], [y]) of [page]. */
    fun pageToScreen(sizes: List<PageSize>, viewportW: Float, gap: Float, view: View, page: Int, x: Float, y: Float): Pt? {
        if (page !in sizes.indices || viewportW <= 0f) return null
        val heights = pageHeights(sizes, viewportW, view.zoom)
        val k = pxPerPoint(viewportW, view.zoom, sizes[page].width)
        if (k <= 0f) return null
        return Pt(view.panX + x * k, absoluteY(page, y * k, heights, gap) - view.scrollY)
    }

    // Hit testing

    /**
     * The topmost item of [page] hit by ([x], [y]) in page points. Each item is drawn at its real size but its hit
     * area is grown on each axis to at least [minDp] dp on screen, given [pxPerPt] pixels per page point and the
     * screen [density] (pixels per dp). Later items are on top.
     */
    fun hitTest(
        items: List<OverlayItem>,
        page: Int,
        x: Float,
        y: Float,
        pxPerPt: Float,
        density: Float,
        minDp: Float = MIN_TOUCH_DP,
        bounds: (OverlayItem) -> PageRect = OverlayPainter::bounds,
    ): OverlayItem? {
        if (pxPerPt <= 0f) return null
        val minPts = minDp * density / pxPerPt
        return items.lastOrNull { item ->
            item.page == page && hitRect(bounds(item), minPts).contains(x, y)
        }
    }

    /** [rect] grown symmetrically so that each side is at least [minPts] long. */
    fun hitRect(rect: PageRect, minPts: Float): PageRect {
        val padX = max(0f, (minPts - rect.width) / 2)
        val padY = max(0f, (minPts - rect.height) / 2)
        return PageRect(rect.left - padX, rect.top - padY, rect.right + padX, rect.bottom + padY)
    }

    // Zoom and pan

    fun clampZoom(zoom: Float): Float = if (zoom.isNaN()) MIN_ZOOM else zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)

    /** Keeps the pages covering the viewer: [pan] in `viewportW - contentW .. 0`, or 0 when the content is narrower. */
    fun clampPan(pan: Float, viewportW: Float, contentW: Float): Float =
        if (contentW <= viewportW) 0f else pan.coerceIn(viewportW - contentW, 0f)

    /** Zoom, horizontal pan in pixels and absolute vertical scroll in pixels. */
    data class View(val zoom: Float, val panX: Float, val scrollY: Float)

    /** Height of each page in pixels at [zoom]. */
    fun pageHeights(sizes: List<PageSize>, viewportW: Float, zoom: Float): List<Float> =
        sizes.map { if (it.width <= 0f) 0f else viewportW * zoom * it.height / it.width }

    fun contentHeight(heights: List<Float>, gap: Float): Float =
        heights.sum() + gap * max(0, heights.size - 1)

    fun maxScroll(heights: List<Float>, gap: Float, viewportH: Float): Float =
        max(0f, contentHeight(heights, gap) - viewportH)

    /** A place in the document: a page and the pixels below its top edge. */
    data class PagePosition(val page: Int, val offset: Float)

    /** The page that contains absolute y ([absY]) and the offset in it. Inside a gap, the page above. */
    fun locate(absY: Float, heights: List<Float>, gap: Float): PagePosition {
        if (heights.isEmpty()) return PagePosition(0, 0f)
        var top = 0f
        for (i in heights.indices) {
            val bottom = top + heights[i]
            if (absY < bottom + gap / 2 || i == heights.lastIndex) {
                return PagePosition(i, absY - top)
            }
            top = bottom + gap
        }
        return PagePosition(heights.lastIndex, 0f)
    }

    /** Absolute y of the point [offset] pixels below the top of [page]. */
    fun absoluteY(page: Int, offset: Float, heights: List<Float>, gap: Float): Float {
        if (heights.isEmpty()) return 0f
        val p = page.coerceIn(0, heights.lastIndex)
        var top = 0f
        for (i in 0 until p) top += heights[i] + gap
        return top + offset
    }

    /** The scroll that puts the top of [page] at the top of the viewer, kept inside the document. */
    fun scrollForPage(page: Int, heights: List<Float>, gap: Float, viewportH: Float): Float =
        absoluteY(page, 0f, heights, gap).coerceIn(0f, maxScroll(heights, gap, viewportH))

    /** The page shown at the middle of the viewer, which the "Page 2/3" indicator reports. */
    fun currentPage(scrollY: Float, viewportH: Float, heights: List<Float>, gap: Float): Int =
        locate(scrollY + viewportH / 2, heights, gap).page

    /** Where in the document the scroll is, from 0 (top) to 1 (end), for a page slider. */
    fun scrollFraction(scrollY: Float, heights: List<Float>, gap: Float, viewportH: Float): Float {
        val max = maxScroll(heights, gap, viewportH)
        return if (max <= 0f) 0f else (scrollY / max).coerceIn(0f, 1f)
    }

    fun scrollForFraction(fraction: Float, heights: List<Float>, gap: Float, viewportH: Float): Float =
        fraction.coerceIn(0f, 1f) * maxScroll(heights, gap, viewportH)

    /**
     * Zooms to [newZoom] (clamped) keeping the document point under the viewer point ([fx], [fy]) where it is, then
     * clamps pan and scroll to the content. The vertical point is found by page and offset, so the gaps between
     * pages, which do not scale, do not shift it.
     */
    fun zoomAbout(
        sizes: List<PageSize>,
        viewportW: Float,
        viewportH: Float,
        gap: Float,
        old: View,
        newZoom: Float,
        fx: Float,
        fy: Float,
    ): View {
        val zoom = clampZoom(newZoom)
        val oldHeights = pageHeights(sizes, viewportW, old.zoom)
        val newHeights = pageHeights(sizes, viewportW, zoom)
        val ratio = zoom / old.zoom
        val panX = clampPan(fx - (fx - old.panX) * ratio, viewportW, viewportW * zoom)
        val at = locate(old.scrollY + fy, oldHeights, gap)
        val oldHeight = oldHeights.getOrElse(at.page) { 0f }
        val newOffset = if (oldHeight > 0f) at.offset * newHeights[at.page] / oldHeight else at.offset
        val scrollY = (absoluteY(at.page, newOffset, newHeights, gap) - fy)
            .coerceIn(0f, maxScroll(newHeights, gap, viewportH))
        return View(zoom, panX, scrollY)
    }

    /** One pan step in pixels, clamped. Vertical scroll stays with the list, so only x is handled here. */
    fun panBy(view: View, dx: Float, viewportW: Float): View =
        view.copy(panX = clampPan(view.panX + dx, viewportW, viewportW * view.zoom))

    /** The zoom a double tap goes to: in on the spot from fit width (or nearly), back to fit width when zoomed. */
    fun doubleTapZoom(zoom: Float): Float = if (zoom < 1.05f) DOUBLE_TAP_ZOOM else MIN_ZOOM

    // View position that survives rotation and process death

    /**
     * The view in units that do not depend on the screen size, so rotating the phone keeps what the user was
     * looking at: [panFraction] is the pan in viewer widths, [page] and [pageFraction] (offset in page heights) give
     * the page at the top of the viewer.
     */
    data class ViewPosition(
        val zoom: Float = 1f,
        val panFraction: Float = 0f,
        val page: Int = 0,
        val pageFraction: Float = 0f,
    )

    fun toPosition(view: View, sizes: List<PageSize>, viewportW: Float, gap: Float): ViewPosition {
        if (viewportW <= 0f) return ViewPosition(view.zoom)
        val heights = pageHeights(sizes, viewportW, view.zoom)
        val at = locate(view.scrollY, heights, gap)
        val h = heights.getOrElse(at.page) { 0f }
        return ViewPosition(view.zoom, view.panX / viewportW, at.page, if (h > 0f) at.offset / h else 0f)
    }

    fun fromPosition(position: ViewPosition, sizes: List<PageSize>, viewportW: Float, viewportH: Float, gap: Float): View {
        val zoom = clampZoom(position.zoom)
        val heights = pageHeights(sizes, viewportW, zoom)
        val page = position.page.coerceIn(0, max(0, sizes.lastIndex))
        val offset = position.pageFraction * heights.getOrElse(page) { 0f }
        return View(
            zoom,
            clampPan(position.panFraction * viewportW, viewportW, viewportW * zoom),
            absoluteY(page, offset, heights, gap).coerceIn(0f, maxScroll(heights, gap, viewportH)),
        )
    }

    // Text size

    /** The size of a new text: the last size the user chose when there is one, else [DEFAULT_TEXT_SIZE]. */
    fun newTextSize(remembered: Float?): Float =
        (remembered?.takeIf { it.isFinite() && it > 0f } ?: DEFAULT_TEXT_SIZE).coerceIn(MIN_SIZE, MAX_SIZE)

    /** Page units to a size in pixels, for tests and callers that need it. */
    fun pxPerPoint(viewportW: Float, zoom: Float, pageWidthPts: Float): Float =
        if (pageWidthPts <= 0f) 0f else viewportW * zoom / pageWidthPts
}
