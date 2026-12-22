package dev.pfongkye.ideas.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class OverlayTest {
    private fun text(id: String, t: String = "Marie") = TextItem(id, 0, 10f, 20f, 12f, t)

    @Test
    fun jsonRoundTripKeepsItemTypesAndEdits() {
        val file = OverlayFile(
            items = listOf(text("a", "Éléonore \"Nô\"\nligne 2"), MarkItem("b", 1, 5f, 6f, 14f, MarkKind.CROSS)),
            formEdits = listOf(FormEditEntry(0, 3, "text", text = "Dupont"), FormEditEntry(1, 2, "choice", indices = listOf(1, 2))),
        )
        assertEquals(file, OverlayJson.decode(OverlayJson.encode(file)))
    }

    @Test
    fun corruptOrMissingJsonMeansNoEdits() {
        assertEquals(OverlayFile(), OverlayJson.decode(null))
        assertEquals(OverlayFile(), OverlayJson.decode(""))
        assertEquals(OverlayFile(), OverlayJson.decode("{not json"))
        assertEquals(OverlayFile(), OverlayJson.decode("""{"items":[{"type":"unknown"}]}"""))
    }

    @Test
    fun undoRedoWalkThroughAddsAndRemoves() {
        val editor = OverlayEditor()
        assertFalse(editor.canUndo.value)
        editor.add(text("a"))
        editor.add(text("b"))
        editor.remove("a")
        assertEquals(listOf("b"), editor.items.value.map { it.id })
        editor.undo()
        assertEquals(listOf("a", "b"), editor.items.value.map { it.id })
        editor.undo()
        editor.undo()
        assertTrue(editor.items.value.isEmpty())
        assertFalse(editor.canUndo.value)
        assertTrue(editor.canRedo.value)
        editor.redo()
        editor.redo()
        assertEquals(listOf("a", "b"), editor.items.value.map { it.id })
    }

    @Test
    fun newEditClearsRedo() {
        val editor = OverlayEditor()
        editor.add(text("a"))
        editor.undo()
        assertTrue(editor.canRedo.value)
        editor.add(text("b"))
        assertFalse(editor.canRedo.value)
    }

    @Test
    fun aDragIsOneUndoStep() {
        val editor = OverlayEditor(listOf(text("a")))
        editor.checkpoint()
        for (i in 1..10) editor.replace(editor.items.value[0].movedTo(10f + i, 20f), record = false)
        assertEquals(20f, editor.items.value[0].x, 0f)
        editor.undo()
        assertEquals(10f, editor.items.value[0].x, 0f)
        assertFalse(editor.canUndo.value)
    }

    @Test
    fun historyIsBounded() {
        val editor = OverlayEditor(maxHistory = 3)
        for (i in 1..10) editor.add(text("t$i"))
        var undos = 0
        while (editor.canUndo.value) { editor.undo(); undos++ }
        assertEquals(3, undos)
    }

    @Test
    fun sizeIsClamped() {
        assertEquals(MIN_SIZE, text("a").withSize(1f).size, 0f)
        assertEquals(MAX_SIZE, text("a").withSize(500f).size, 0f)
        assertEquals(MAX_SIZE, MarkItem("m", 0, 0f, 0f, 14f, MarkKind.TICK).withSize(500f).size, 0f)
    }

    @Test
    fun frenchDate() {
        assertEquals("05/03/2026", formatFrenchDate(LocalDate.of(2026, 3, 5)))
        assertEquals("31/12/2025", formatFrenchDate(LocalDate.of(2025, 12, 31)))
    }
}
