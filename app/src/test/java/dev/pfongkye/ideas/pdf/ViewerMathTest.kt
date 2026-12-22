package dev.pfongkye.ideas.pdf

import dev.pfongkye.ideas.pdf.ViewerMath.Gesture
import dev.pfongkye.ideas.pdf.ViewerMath.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerMathTest {
    private val a4 = PageSize(595f, 842f)
    private val sizes = listOf(a4, a4, a4)
    private val w = 1080f
    private val h = 1800f
    private val gap = 36f

    // Gesture classification

    @Test
    fun movementWithinSlopIsATapWhenReleased() {
        assertEquals(Gesture.TAP, ViewerMath.classify(3f, 4f, 5f, startedOnSelected = false, released = true))
        assertEquals(Gesture.PENDING, ViewerMath.classify(3f, 4f, 5f, startedOnSelected = false, released = false))
    }

    @Test
    fun justBeyondSlopScrollsWhenNotOnTheSelectedItem() {
        assertEquals(Gesture.SCROLL, ViewerMath.classify(3f, 4.1f, 5f, startedOnSelected = false, released = false))
        assertEquals(Gesture.SCROLL, ViewerMath.classify(0f, -200f, 5f, startedOnSelected = false, released = true))
    }

    @Test
    fun dragOnTheSelectedItemMovesIt() {
        assertEquals(Gesture.DRAG_ITEM, ViewerMath.classify(0f, 9f, 5f, startedOnSelected = true, released = false))
        assertEquals(Gesture.TAP, ViewerMath.classify(0f, 5f, 5f, startedOnSelected = true, released = true))
    }

    // Hit testing

    private fun mark(id: String, x: Float, y: Float) = MarkItem(id, 0, x, y, 14f, MarkKind.TICK)

    @Test
    fun hitAreaIsAtLeast48DpAtSeveralDensities() {
        val item = mark("m", 100f, 100f)
        val bounds = { i: OverlayItem -> PageRect(i.x, i.y, i.x + i.size, i.y + i.size) }
        for (density in listOf(1f, 2f, 2.625f, 3.5f)) {
            val pxPerPt = 1080f / 595f
            val minPts = 48f * density / pxPerPt
            val centre = 107f
            val edge = minPts / 2 - 0.5f
            assertNotNull("density $density", ViewerMath.hitTest(listOf(item), 0, centre + edge, centre, pxPerPt, density, bounds = bounds))
            assertNotNull("density $density", ViewerMath.hitTest(listOf(item), 0, centre, centre - edge, pxPerPt, density, bounds = bounds))
            assertNull("density $density", ViewerMath.hitTest(listOf(item), 0, centre + minPts / 2 + 1f, centre, pxPerPt, density, bounds = bounds))
        }
    }

    @Test
    fun bigItemsAreNotGrown() {
        val rect = PageRect(0f, 0f, 200f, 100f)
        assertEquals(rect, ViewerMath.hitRect(rect, 40f))
        val grown = ViewerMath.hitRect(PageRect(0f, 0f, 10f, 100f), 40f)
        assertEquals(-15f, grown.left, 0f)
        assertEquals(25f, grown.right, 0f)
        assertEquals(0f, grown.top, 0f)
    }

    @Test
    fun topmostItemOnTheSamePageWins() {
        val a = mark("a", 100f, 100f)
        val b = mark("b", 102f, 100f)
        val other = MarkItem("c", 1, 100f, 100f, 14f, MarkKind.TICK)
        val bounds = { i: OverlayItem -> PageRect(i.x, i.y, i.x + i.size, i.y + i.size) }
        assertEquals("b", ViewerMath.hitTest(listOf(a, b, other), 0, 105f, 105f, 2f, 2f, bounds = bounds)?.id)
        assertNull(ViewerMath.hitTest(listOf(a), 0, 105f, 105f, 0f, 2f, bounds = bounds))
    }

    // Zoom and pan

    @Test
    fun zoomIsClamped() {
        assertEquals(1f, ViewerMath.clampZoom(0.3f), 0f)
        assertEquals(4f, ViewerMath.clampZoom(9f), 0f)
        assertEquals(2f, ViewerMath.clampZoom(2f), 0f)
        assertEquals(1f, ViewerMath.clampZoom(Float.NaN), 0f)
    }

    @Test
    fun panIsClampedToTheContent() {
        assertEquals(0f, ViewerMath.clampPan(50f, 1000f, 2500f), 0f)
        assertEquals(-1500f, ViewerMath.clampPan(-4000f, 1000f, 2500f), 0f)
        assertEquals(-300f, ViewerMath.clampPan(-300f, 1000f, 2500f), 0f)
        assertEquals(0f, ViewerMath.clampPan(-300f, 1000f, 1000f), 0f)
    }

    @Test
    fun zoomAboutKeepsTheFocalPointFixed() {
        val old = View(1f, 0f, 700f)
        val fx = 400f
        val fy = 600f
        val v = ViewerMath.zoomAbout(sizes, w, h, gap, old, 2.5f, fx, fy)
        assertEquals(2.5f, v.zoom, 0f)
        // Horizontal: the document x under the finger is unchanged.
        assertEquals((fx - old.panX) / old.zoom, (fx - v.panX) / v.zoom, 0.01f)
        // Vertical: same page and same fraction of the page under the finger.
        val before = ViewerMath.locate(old.scrollY + fy, ViewerMath.pageHeights(sizes, w, 1f), gap)
        val after = ViewerMath.locate(v.scrollY + fy, ViewerMath.pageHeights(sizes, w, 2.5f), gap)
        assertEquals(before.page, after.page)
        assertEquals(before.offset / (w * 842f / 595f), after.offset / (w * 2.5f * 842f / 595f), 0.001f)
    }

    @Test
    fun zoomAboutClampsZoomAndPan() {
        val v = ViewerMath.zoomAbout(sizes, w, h, gap, View(1f, 0f, 0f), 10f, 0f, 0f)
        assertEquals(4f, v.zoom, 0f)
        assertEquals(0f, v.panX, 0f)
        val right = ViewerMath.zoomAbout(sizes, w, h, gap, View(1f, 0f, 0f), 4f, w, 0f)
        assertEquals(w * (1 - 4f), right.panX, 0.01f)
        val out = ViewerMath.zoomAbout(sizes, w, h, gap, View(4f, -2000f, 3000f), 1f, 500f, 500f)
        assertEquals(0f, out.panX, 0f)
        assertTrue(out.scrollY >= 0f)
    }

    @Test
    fun doubleTapZoomsInThenBackToFit() {
        assertEquals(ViewerMath.DOUBLE_TAP_ZOOM, ViewerMath.doubleTapZoom(1f), 0f)
        assertEquals(1f, ViewerMath.doubleTapZoom(2.5f), 0f)
        assertEquals(1f, ViewerMath.doubleTapZoom(4f), 0f)
        val zoomed = ViewerMath.zoomAbout(sizes, w, h, gap, View(1f, 0f, 0f), ViewerMath.doubleTapZoom(1f), 300f, 400f)
        val fit = ViewerMath.zoomAbout(sizes, w, h, gap, zoomed, ViewerMath.doubleTapZoom(zoomed.zoom), 300f, 400f)
        assertEquals(1f, fit.zoom, 0f)
        assertEquals(0f, fit.panX, 0f)
    }

    @Test
    fun panByMovesAndClamps() {
        val v = ViewerMath.panBy(View(2f, -100f, 0f), -50f, w)
        assertEquals(-150f, v.panX, 0f)
        assertEquals(-w, ViewerMath.panBy(View(2f, -100f, 0f), -5000f, w).panX, 0f)
        assertEquals(0f, ViewerMath.panBy(View(1f, 0f, 0f), 80f, w).panX, 0f)
    }

    // Pages and offsets

    private val heights = ViewerMath.pageHeights(sizes, w, 1f)

    @Test
    fun pageForOffset() {
        val ph = heights[0]
        assertEquals(0, ViewerMath.locate(10f, heights, gap).page)
        assertEquals(1, ViewerMath.locate(ph + gap + 10f, heights, gap).page)
        assertEquals(2, ViewerMath.locate(1e6f, heights, gap).page)
        assertEquals(0, ViewerMath.locate(ph + 5f, heights, gap).page)
        assertEquals(1, ViewerMath.locate(ph + gap - 5f, heights, gap).page)
    }

    @Test
    fun offsetForPageRoundTrips() {
        val y = ViewerMath.absoluteY(1, 123f, heights, gap)
        val at = ViewerMath.locate(y, heights, gap)
        assertEquals(1, at.page)
        assertEquals(123f, at.offset, 0.01f)
        assertEquals(heights[0] + gap, ViewerMath.scrollForPage(1, heights, gap, h), 0.01f)
        // The last page cannot scroll past the end of the document.
        assertEquals(ViewerMath.maxScroll(heights, gap, 3000f), ViewerMath.scrollForPage(2, heights, gap, 3000f), 0.01f)
        assertEquals(0f, ViewerMath.scrollForPage(0, heights, gap, h), 0f)
    }

    @Test
    fun currentPageIsTheOneAtTheMiddleOfTheViewer() {
        assertEquals(0, ViewerMath.currentPage(0f, h, heights, gap))
        assertEquals(1, ViewerMath.currentPage(heights[0] + gap, h, heights, gap))
        assertEquals(2, ViewerMath.currentPage(ViewerMath.maxScroll(heights, gap, h), h, heights, gap))
    }

    @Test
    fun scrollFractionRoundTrips() {
        val max = ViewerMath.maxScroll(heights, gap, h)
        assertEquals(0.5f, ViewerMath.scrollFraction(max / 2, heights, gap, h), 0.001f)
        assertEquals(max / 4, ViewerMath.scrollForFraction(0.25f, heights, gap, h), 0.01f)
        assertEquals(0f, ViewerMath.scrollFraction(10f, listOf(100f), gap, 500f), 0f)
        assertEquals(max, ViewerMath.scrollForFraction(3f, heights, gap, h), 0.01f)
    }

    @Test
    fun positionSurvivesRotation() {
        // Portrait 1080x1800, zoom 2, looking at one third down page 2.
        val portrait = View(2f, -300f, ViewerMath.absoluteY(1, 0.33f * ViewerMath.pageHeights(sizes, w, 2f)[1], ViewerMath.pageHeights(sizes, w, 2f), gap))
        val saved = ViewerMath.toPosition(portrait, sizes, w, gap)
        assertEquals(1, saved.page)
        assertEquals(0.33f, saved.pageFraction, 0.001f)
        // Landscape 2000x900.
        val landscape = ViewerMath.fromPosition(saved, sizes, 2000f, 900f, gap)
        assertEquals(2f, landscape.zoom, 0f)
        assertEquals(-300f / w * 2000f, landscape.panX, 0.01f)
        val back = ViewerMath.toPosition(landscape, sizes, 2000f, gap)
        assertEquals(1, back.page)
        assertEquals(0.33f, back.pageFraction, 0.001f)
    }

    @Test
    fun badSavedPositionIsClamped() {
        val v = ViewerMath.fromPosition(ViewerMath.ViewPosition(zoom = 99f, panFraction = -50f, page = 77, pageFraction = 9f), sizes, w, h, gap)
        assertEquals(4f, v.zoom, 0f)
        assertEquals(w * (1 - 4f), v.panX, 0.01f)
        assertTrue(v.scrollY <= ViewerMath.maxScroll(ViewerMath.pageHeights(sizes, w, 4f), gap, h))
    }

    // Text size

    @Test
    fun defaultTextSizeIsNinePoints() {
        assertEquals(9f, DEFAULT_TEXT_SIZE, 0f)
        assertEquals(9f, ViewerMath.newTextSize(null), 0f)
    }

    @Test
    fun rememberedSizeIsUsedAndClamped() {
        assertEquals(11f, ViewerMath.newTextSize(11f), 0f)
        assertEquals(MIN_SIZE, ViewerMath.newTextSize(1f), 0f)
        assertEquals(MAX_SIZE, ViewerMath.newTextSize(500f), 0f)
        assertEquals(9f, ViewerMath.newTextSize(Float.NaN), 0f)
        assertEquals(9f, ViewerMath.newTextSize(-3f), 0f)
    }
}
