package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DrawViewModelTextTest {
    private fun vm() = DrawViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun DrawViewModel.type(x: Float, y: Float, text: String) {
        tapText(x, y)
        editText(text)
        commitText()
    }

    @Test
    fun typedTextIsOnlyOnThePageAfterCommit() {
        val m = vm()
        m.tapText(10f, 10f)
        m.editText("Hi")
        assertTrue(m.state.history.texts.isEmpty())
        assertFalse(m.state.dirty)
        m.commitText()
        assertEquals(listOf("Hi"), m.state.history.texts.map { it.text })
        assertTrue(m.state.dirty)
        assertNull(m.editing)
    }

    @Test
    fun blankNewBoxIsNotAdded() {
        val m = vm()
        m.tapText(10f, 10f)
        m.editText("  ")
        m.commitText()
        assertTrue(m.state.history.texts.isEmpty())
        assertFalse(m.state.dirty)
    }

    @Test
    fun emptyingAnExistingBoxRemovesIt() {
        val m = vm()
        m.type(10f, 10f, "Hi")
        m.tapText(12f, 12f)
        assertEquals("Hi", m.editing?.text)
        m.editText("")
        m.commitText()
        assertTrue(m.state.history.texts.isEmpty())
    }

    @Test
    fun deleteRemovesTheBoxBeingEdited() {
        val m = vm()
        m.type(10f, 10f, "Hi")
        m.tapText(12f, 12f)
        m.deleteText()
        assertTrue(m.state.history.texts.isEmpty())
        assertNull(m.editing)
    }

    @Test
    fun deleteOfANewBoxAddsNothing() {
        val m = vm()
        m.tapText(10f, 10f)
        m.editText("Hi")
        m.deleteText()
        assertTrue(m.state.history.texts.isEmpty())
    }

    @Test
    fun aTapWhileTypingOnlyFinishesTheTyping() {
        val m = vm()
        m.tapText(10f, 10f)
        m.editText("Hi")
        m.tapText(300f, 300f)
        assertEquals(1, m.state.history.texts.size)
        assertNull(m.editing)
    }

    @Test
    fun aDragIsOneUndoStep() {
        val m = vm()
        m.type(10f, 10f, "Hi")
        val start = m.state.history.texts.single()
        m.beginTextDrag(12f, 12f)
        m.dragText(5f, 0f)
        m.dragText(5f, 5f)
        m.endTextDrag()
        val moved = m.state.history.texts.single()
        assertEquals(start.x + 10f, moved.x, 0.01f)
        assertEquals(start.y + 5f, moved.y, 0.01f)
        m.undo()
        assertEquals(start.x, m.state.history.texts.single().x, 0.01f)
    }

    @Test
    fun undoCommitsPendingTextFirstSoTheFirstUndoRemovesIt() {
        val m = vm()
        m.tapText(10f, 10f)
        m.editText("Hi")
        m.undo()
        assertTrue(m.state.history.texts.isEmpty())
        assertNull(m.editing)
        m.redo()
        assertEquals(1, m.state.history.texts.size)
    }
}
