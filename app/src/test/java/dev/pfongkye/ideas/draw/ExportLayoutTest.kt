package dev.pfongkye.ideas.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportLayoutTest {
    private fun x(l: ExportLayout, world: Float) = world * l.pxPerDp + l.translateXPx
    private fun y(l: ExportLayout, world: Float) = world * l.pxPerDp + l.translateYPx

    @Test
    fun strokeInTheMiddleOfThePageStaysInTheMiddleOfThePng() {
        // A drawing in the middle of a 360 x 640 dp page, as dp world units.
        val l = ExportLayout.of(left = 130f, top = 300f, right = 230f, bottom = 340f)
        assertEquals((130f + 230f) / 2 * l.pxPerDp + l.translateXPx, l.widthPx / 2f, 1f)
        assertEquals((300f + 340f) / 2 * l.pxPerDp + l.translateYPx, l.heightPx / 2f, 1f)
    }

    @Test
    fun marginSurroundsTheDrawing() {
        val l = ExportLayout.of(10f, 20f, 310f, 270f)
        assertEquals(ExportLayout.MARGIN_DP * l.pxPerDp, x(l, 10f), 0.01f)
        assertEquals(ExportLayout.MARGIN_DP * l.pxPerDp, y(l, 20f), 0.01f)
        assertEquals(l.widthPx - ExportLayout.MARGIN_DP * l.pxPerDp, x(l, 310f), 1f)
    }

    @Test
    fun largeDrawingsAreScaledDownToTheLimit() {
        val l = ExportLayout.of(0f, 0f, 4000f, 100f)
        assertTrue(l.pxPerDp < ExportLayout.PX_PER_DP)
        assertTrue(l.widthPx <= ExportLayout.MAX_SIDE_PX)
    }

    @Test
    fun smallDrawingsGetTheMinimumSide() {
        val l = ExportLayout.of(0f, 0f, 1f, 1f)
        assertEquals(ExportLayout.MIN_SIDE_PX, l.widthPx)
        assertEquals(ExportLayout.MIN_SIDE_PX, l.heightPx)
    }
}
