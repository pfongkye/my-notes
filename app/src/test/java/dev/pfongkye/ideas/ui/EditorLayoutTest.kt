package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorLayoutTest {
    @Test
    fun portraitPhoneUsesTheStrip() {
        assertEquals(EditorLayoutClass.PORTRAIT_COMPACT, layoutClassFor(360f, 780f, 1.0f))
        assertEquals(EditorLayoutClass.PORTRAIT_COMPACT, layoutClassFor(360f, 780f, 1.3f))
    }

    @Test
    fun landscapePhoneUsesTheRail() {
        assertEquals(EditorLayoutClass.LANDSCAPE_RAIL, layoutClassFor(800f, 360f, 1.0f))
        assertEquals(EditorLayoutClass.LANDSCAPE_RAIL, layoutClassFor(800f, 360f, 1.3f))
    }

    @Test
    fun pageGetsMoreThanSeventyPercentInPortraitAtLargeFont() {
        // Smallest common phone window with the status and navigation bars (48 dp) taken off.
        val share = pageHeightShare(EditorLayoutClass.PORTRAIT_COMPACT, 640f, 1.3f, systemBarsDp = 48f)
        assertTrue("share=$share", share > 0.7f)
        assertTrue(pageHeightShare(EditorLayoutClass.PORTRAIT_COMPACT, 780f, 1.3f, systemBarsDp = 48f) > 0.75f)
    }

    @Test
    fun landscapePageUsesAlmostTheFullHeight() {
        val share = pageHeightShare(EditorLayoutClass.LANDSCAPE_RAIL, 360f, 1.3f, systemBarsDp = 24f)
        assertTrue("share=$share", share > 0.75f)
    }

    @Test
    fun shortPortraitWindowWithBigFontFallsBackToTheRail() {
        // A 360 x 400 split-screen window at font scale 2: the strip would leave less than 70 percent.
        assertEquals(EditorLayoutClass.LANDSCAPE_RAIL, layoutClassFor(360f, 400f, 2.0f))
        assertEquals(EditorLayoutClass.PORTRAIT_COMPACT, layoutClassFor(360f, 400f, 1.0f))
    }

    @Test
    fun immersiveGivesTheWholeHeight() {
        assertEquals(1f, pageHeightShare(EditorLayoutClass.PORTRAIT_COMPACT, 700f, 1.3f, immersive = true), 0.0001f)
        assertEquals(0f, pageHeightShare(EditorLayoutClass.PORTRAIT_COMPACT, 0f, 1.3f), 0f)
    }

    @Test
    fun stripAndRailGrowWithTheFont() {
        assertTrue(toolStripHeightDp(1.3f) > toolStripHeightDp(1.0f))
        assertTrue(railWidthDp(1.3f) > railWidthDp(1.0f))
        assertEquals(toolStripHeightDp(1.0f), toolStripHeightDp(0.8f), 0f)
    }

    private fun place(top: Float, bottom: Float, left: Float = 100f, right: Float = 200f) =
        floatingBarPlacement(left, top, right, bottom, barW = 150f, barH = 48f, viewW = 360f, viewH = 600f, gap = 8f, margin = 8f)

    @Test
    fun barSitsAboveTheItemCenteredOnIt() {
        val p = place(top = 300f, bottom = 330f)
        assertFalse(p.below)
        assertEquals(300f - 8f - 48f, p.y, 0.001f)
        assertEquals(150f - 75f, p.x, 0.001f)
    }

    @Test
    fun barFlipsBelowNearTheTop() {
        val p = place(top = 20f, bottom = 50f)
        assertTrue(p.below)
        assertEquals(58f, p.y, 0.001f)
    }

    @Test
    fun barIsClampedAtTheSideEdges() {
        assertEquals(8f, place(300f, 330f, left = 0f, right = 40f).x, 0.001f)
        assertEquals(360f - 150f - 8f, place(300f, 330f, left = 330f, right = 360f).x, 0.001f)
    }

    @Test
    fun barStaysInsideWhenTheItemFillsTheView() {
        val p = place(top = -200f, bottom = 900f)
        assertFalse(p.below)
        assertTrue(p.y >= 8f && p.y <= 600f - 48f - 8f)
    }

    @Test
    fun barNearTheBottomGoesAboveEvenWhenThereIsNoRoomBelow() {
        val p = place(top = 560f, bottom = 590f)
        assertFalse(p.below)
        assertEquals(560f - 56f, p.y, 0.001f)
    }

    @Test
    fun railUsesTwoColumnsWhenTheToolsDoNotFit() {
        assertEquals(1, railColumns(312f, 1.0f, 6))
        assertEquals(2, railColumns(312f, 1.3f, 6))
        assertEquals(1, railColumns(600f, 1.3f, 6))
    }
}
