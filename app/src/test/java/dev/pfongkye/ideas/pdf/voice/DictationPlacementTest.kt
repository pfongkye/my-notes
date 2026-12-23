package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.OverlayEditor
import dev.pfongkye.ideas.pdf.TextItem
import dev.pfongkye.ideas.backup.BackupPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DictationPlacementTest {
    @Test
    fun aDictatedTextBecomesATextItemAndUndoRemovesIt() {
        val overlay = OverlayEditor()
        val id = DictationPlacement.place(overlay, DictationTarget.NewAt(1, 120f, 300f), "Jean Dupont", 12f) { "new" }
        assertEquals("new", id)
        val item = overlay.items.value.single() as TextItem
        assertEquals(TextItem("new", 1, 120f, 300f, 12f, "Jean Dupont"), item)
        assertTrue(overlay.canUndo.value)
        overlay.undo()
        assertTrue(overlay.items.value.isEmpty())
        overlay.redo()
        assertEquals(1, overlay.items.value.size)
    }

    @Test
    fun theNewItemStaysEditableAndDraggable() {
        val overlay = OverlayEditor()
        val id = DictationPlacement.place(overlay, DictationTarget.NewAt(0, 10f, 20f), "Lyon", 12f)!!
        val placed = overlay.items.value.single() as TextItem
        overlay.replace(placed.copy(text = "Lyon 3e"))
        overlay.replace(placed.copy(text = "Lyon 3e").movedTo(50f, 60f))
        val moved = overlay.items.value.single { it.id == id } as TextItem
        assertEquals("Lyon 3e", moved.text)
        assertEquals(50f, moved.x, 0f)
        assertEquals(60f, moved.y, 0f)
    }

    @Test
    fun dictatingIntoASelectedItemReplacesItsTextInOneUndoStep() {
        val overlay = OverlayEditor(listOf(TextItem("a", 0, 5f, 6f, 11f, "Dupond")))
        val id = DictationPlacement.place(overlay, DictationTarget.Existing("a"), "Dupont", 99f)
        assertEquals("a", id)
        val item = overlay.items.value.single() as TextItem
        assertEquals("Dupont", item.text)
        assertEquals(11f, item.size, 0f)
        assertEquals(5f, item.x, 0f)
        overlay.undo()
        assertEquals("Dupond", (overlay.items.value.single() as TextItem).text)
        assertFalse(overlay.canUndo.value)
    }

    @Test
    fun aBlankTextOrAMissingItemPlacesNothing() {
        val overlay = OverlayEditor()
        assertNull(DictationPlacement.place(overlay, DictationTarget.NewAt(0, 1f, 1f), "  ", 12f))
        assertNull(DictationPlacement.place(overlay, DictationTarget.Existing("gone"), "x", 12f))
        assertNull(DictationPlacement.place(overlay, DictationTarget.Field("a"), "x", 12f))
        assertTrue(overlay.items.value.isEmpty())
        assertFalse(overlay.canUndo.value)
    }

    @Test
    fun theDictationFolderIsNotPartOfAnyBackup() {
        // The runner writes to <cacheDir>/dictation. A backup restores only these locations.
        assertFalse(BackupPaths.isAllowed("cache/dictation/dictation-1.m4a"))
        assertFalse(BackupPaths.isAllowed("dictation/dictation-1.m4a"))
        assertFalse(BackupPaths.isAllowed("files/dictation/dictation-1.m4a"))
        assertNotNull(BackupPaths.PDF_PREFIX)
    }
}
