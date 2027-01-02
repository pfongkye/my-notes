package dev.pfongkye.ideas.learn.tree

import dev.pfongkye.ideas.learn.tree.layout.placeCallout
import dev.pfongkye.ideas.learn.tree.model.CalloutState
import dev.pfongkye.ideas.learn.tree.model.TapAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalloutLogicTest {
    // Selection rule.
    @Test
    fun tapOnFullLabelActivatesAtOnce() {
        val (s, a) = CalloutState().tap("a", labelFull = true)
        assertEquals(TapAction.ACTIVATE, a)
        assertNull(s.selectedId)
    }

    @Test
    fun tapOnCutOffLabelSelectsThenSecondTapActivates() {
        val (s1, a1) = CalloutState().tap("a", labelFull = false)
        assertEquals(TapAction.SELECT, a1)
        assertEquals("a", s1.selectedId)
        assertEquals("a", s1.shownId)
        val (s2, a2) = s1.tap("a", labelFull = false)
        assertEquals(TapAction.ACTIVATE, a2)
        assertNull(s2.selectedId)
    }

    @Test
    fun tapOnAnotherCutOffNodeMovesTheSelection() {
        val (s, a) = CalloutState(selectedId = "a").tap("b", labelFull = false)
        assertEquals(TapAction.SELECT, a)
        assertEquals("b", s.selectedId)
    }

    @Test
    fun tapOnAFullLabelNodeWhileAnotherIsSelectedActivatesThatNode() {
        val (s, a) = CalloutState(selectedId = "a").tap("b", labelFull = true)
        assertEquals(TapAction.ACTIVATE, a)
        assertNull(s.selectedId)
    }

    @Test
    fun tapOutsideClearsTheSelection() {
        val (s, a) = CalloutState(selectedId = "a").tap(null, false)
        assertEquals(TapAction.CLEAR, a)
        assertNull(s.selectedId)
    }

    // Hover and focus.
    @Test
    fun hoverWinsOverSelectionWhichWinsOverFocus() {
        var s = CalloutState().focus("f")
        assertEquals("f", s.shownId)
        s = s.tap("a", false).first
        assertEquals("a", s.shownId)
        s = s.hover("h")
        assertEquals("h", s.shownId)
        s = s.hover(null)
        assertEquals("a", s.shownId)
    }

    @Test
    fun hoverDoesNotChangeTheSelection() {
        val s = CalloutState(selectedId = "a").hover("b")
        assertEquals("a", s.selectedId)
    }

    @Test
    fun blurOnlyClearsTheSameNode() {
        val s = CalloutState().focus("b")
        assertEquals("b", s.blur("a").focusedId)
        assertNull(s.blur("b").focusedId)
    }

    // Placement.
    private fun place(ax: Float, ay: Float, w: Float = 100f, h: Float = 40f) =
        placeCallout(ax, ay, 10f, w, h, 400f, 600f, margin = 8f, gap = 6f)

    @Test
    fun placedAboveAndCentredWhenThereIsRoom() {
        val p = place(200f, 300f)
        assertTrue(p.above)
        assertEquals(150f, p.x, 0.01f)
        assertEquals(300f - 10f - 6f - 40f, p.y, 0.01f)
    }

    @Test
    fun flipsBelowNearTheTop() {
        val p = place(200f, 30f)
        assertFalse(p.above)
        assertEquals(30f + 10f + 6f, p.y, 0.01f)
    }

    @Test
    fun clampedToTheLeftAndRightEdges() {
        assertEquals(8f, place(5f, 300f).x, 0.01f)
        assertEquals(400f - 8f - 100f, place(398f, 300f).x, 0.01f)
    }

    @Test
    fun clampedAtTheBottomWhenBelowWouldOverflow() {
        val p = place(200f, 590f, h = 40f)
        assertTrue(p.y + 40f <= 600f - 8f + 0.01f)
    }

    @Test
    fun alwaysInsideTheViewForAnyAnchor() {
        for (ax in listOf(-50f, 0f, 200f, 400f, 900f)) for (ay in listOf(-50f, 0f, 300f, 600f, 900f)) {
            val p = place(ax, ay)
            assertTrue("$ax,$ay", p.x >= 8f && p.x + 100f <= 392f + 0.01f && p.y >= 8f && p.y + 40f <= 592f + 0.01f)
        }
    }

    @Test
    fun oversizedCalloutPinsToTheMargin() {
        val p = placeCallout(200f, 300f, 10f, 500f, 700f, 400f, 600f, 8f, 6f)
        assertEquals(8f, p.x, 0.01f)
        assertEquals(8f, p.y, 0.01f)
    }
}
