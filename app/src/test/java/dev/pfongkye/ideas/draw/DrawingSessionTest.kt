package dev.pfongkye.ideas.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawingSessionTest {
    private fun state() = DrawingState<String>()

    @Test
    fun newPageCannotBeSavedAndIsNotDirty() {
        val s = state()
        assertFalse(s.canSave)
        assertFalse(s.dirty)
    }

    @Test
    fun finishedStrokesAreAddedAndUndoable() {
        val s = state().finished(listOf("a")).finished(listOf("b"))
        assertEquals(listOf("a", "b"), s.history.items)
        assertTrue(s.canSave)
        assertTrue(s.dirty)
        val undone = s.undone()
        assertEquals(listOf("a"), undone.history.items)
        assertEquals(listOf("a", "b"), undone.redone().history.items)
    }

    @Test
    fun newStrokeDropsTheRedoSteps() {
        val s = state().finished(listOf("a")).undone().finished(listOf("b"))
        assertFalse(s.history.canRedo)
        assertEquals(listOf("b"), s.history.items)
    }

    @Test
    fun clearCanBeUndone() {
        val s = state().finished(listOf("a", "b")).cleared()
        assertTrue(s.history.items.isEmpty())
        assertFalse(s.canSave)
        assertEquals(listOf("a", "b"), s.undone().history.items)
    }

    @Test
    fun clearingAnEmptyPageAddsNoStep() {
        assertFalse(state().cleared().history.canUndo)
    }

    @Test
    fun eraserDragIsOneUndoStep() {
        val s = state().finished(listOf("a", "b", "c"))
            .erased(listOf("a"))
            .erased(listOf("b"), sameGesture = true)
        assertEquals(listOf("c"), s.history.items)
        assertEquals(listOf("a", "b", "c"), s.undone().history.items)
    }

    @Test
    fun erasingNothingChangesNothing() {
        val s = state().finished(listOf("a"))
        assertEquals(s.history, s.history.remove(listOf("zzz")))
    }

    @Test
    fun undoAndRedoOnAnEmptyHistoryAreNoOps() {
        val h = DrawingHistory<String>()
        assertEquals(h, h.undo())
        assertEquals(h, h.redo())
    }

    @Test
    fun loadedDrawingStartsWithNoUndoSteps() {
        val s = DrawingState(history = DrawingHistory(listOf("a", "b")))
        assertTrue(s.canSave)
        assertFalse(s.history.canUndo)
        assertFalse(s.dirty)
    }

    @Test
    fun colorChoiceLeavesTheEraser() {
        val s = state().withTool(DrawTool.ERASER).withColor(DRAW_COLORS[2])
        assertEquals(DrawTool.PEN, s.settings.tool)
        assertEquals(DRAW_COLORS[2], s.settings.colorArgb)
        assertEquals(DrawTool.HIGHLIGHTER, state().withTool(DrawTool.HIGHLIGHTER).withColor(DRAW_COLORS[1]).settings.tool)
    }

    @Test
    fun widthsAndHighlighterAlpha() {
        val pen = ToolSettings()
        assertEquals(3f, pen.widthDp, 0f)
        assertEquals(8f, pen.copy(thick = true).widthDp, 0f)
        val marker = ToolSettings(tool = DrawTool.HIGHLIGHTER, colorArgb = DRAW_COLORS[1])
        assertTrue(marker.widthDp > pen.copy(thick = true).widthDp)
        assertEquals(0x66, marker.strokeColorArgb ushr 24)
        assertEquals(DRAW_COLORS[1] and 0xFFFFFF, marker.strokeColorArgb and 0xFFFFFF)
        assertEquals(pen.colorArgb, pen.strokeColorArgb)
    }
}
