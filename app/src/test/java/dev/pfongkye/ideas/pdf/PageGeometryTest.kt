package dev.pfongkye.ideas.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PageGeometryTest {
    // A 200 x 100 box whose lower left corner is at (10, 20) in user space.
    private fun geometry(rotation: Int) = PageGeometry(10f, 20f, 200f, 100f, rotation)

    private fun assertPt(x: Float, y: Float, p: Pt) {
        assertEquals(x, p.x, 0.001f)
        assertEquals(y, p.y, 0.001f)
    }

    @Test
    fun noRotationFlipsY() {
        val g = geometry(0)
        assertEquals(200f, g.displayWidth, 0f)
        assertEquals(100f, g.displayHeight, 0f)
        // Lower left corner of the box is the lower left of the display.
        assertPt(0f, 100f, g.userToDisplay(Pt(10f, 20f)))
        // Upper left corner of the box is the top left of the display.
        assertPt(0f, 0f, g.userToDisplay(Pt(10f, 120f)))
        assertPt(200f, 0f, g.userToDisplay(Pt(210f, 120f)))
    }

    @Test
    fun rotate90TurnsTheBoxClockwise() {
        val g = geometry(90)
        assertEquals(100f, g.displayWidth, 0f)
        assertEquals(200f, g.displayHeight, 0f)
        // Lower left goes to the top left, upper left to the top right.
        assertPt(0f, 0f, g.userToDisplay(Pt(10f, 20f)))
        assertPt(100f, 0f, g.userToDisplay(Pt(10f, 120f)))
        assertPt(0f, 200f, g.userToDisplay(Pt(210f, 20f)))
    }

    @Test
    fun rotate180() {
        val g = geometry(180)
        assertPt(200f, 0f, g.userToDisplay(Pt(10f, 20f)))
        assertPt(0f, 100f, g.userToDisplay(Pt(210f, 120f)))
    }

    @Test
    fun rotate270() {
        val g = geometry(270)
        assertEquals(100f, g.displayWidth, 0f)
        // Lower left goes to the bottom right, upper left to the bottom left.
        assertPt(100f, 200f, g.userToDisplay(Pt(10f, 20f)))
        assertPt(0f, 200f, g.userToDisplay(Pt(10f, 120f)))
        assertPt(100f, 0f, g.userToDisplay(Pt(210f, 20f)))
    }

    @Test
    fun roundTripsForEveryRotation() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val g = geometry(rotation)
            for (p in listOf(Pt(10f, 20f), Pt(55.5f, 99f), Pt(210f, 120f))) {
                val back = g.displayToUser(g.userToDisplay(p))
                assertPt(p.x, p.y, back)
            }
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOddRotation() {
        geometry(45)
    }

    @Test
    fun zoomScalesAndRoundTrips() {
        val base = ViewTransform(pageWidthPts = 595f, widthPx = 360f)
        val zoomed = ViewTransform(pageWidthPts = 595f, widthPx = 360f * 2.5f)
        val p = Pt(123.4f, 456.7f)
        assertEquals(base.toPx(p).x * 2.5f, zoomed.toPx(p).x, 0.01f)
        val back = zoomed.toPoints(zoomed.toPx(p))
        assertPt(p.x, p.y, back)
    }
}
