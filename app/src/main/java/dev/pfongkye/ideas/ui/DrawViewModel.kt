package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.ink.strokes.Stroke
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.draw.DrawTool
import dev.pfongkye.ideas.draw.DrawingFiles
import dev.pfongkye.ideas.draw.DrawingHistory
import dev.pfongkye.ideas.draw.DrawingState
import dev.pfongkye.ideas.draw.DrawnStroke
import dev.pfongkye.ideas.draw.InkDrawing
import dev.pfongkye.ideas.draw.PendingDrawing
import dev.pfongkye.ideas.draw.TextBox
import dev.pfongkye.ideas.draw.TextBoxes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Why the drawing screen is showing a message. */
enum class DrawMessage { LOAD_FAILED, SAVE_FAILED }

/** The text box open in the keyboard field. [id] is null for a box that is not on the page yet. */
data class TextEdit(val id: Int?, val text: String, val x: Float, val y: Float, val sizeDp: Float, val colorArgb: Int)

/**
 * Strokes, tools and undo history of the open drawing. It lives in the activity's ViewModel store,
 * so rotation and a trip to another screen do not lose the drawing. The state is Compose state,
 * because Ink asks that finished strokes reach the screen in the same frame.
 */
class DrawViewModel(application: Application) : AndroidViewModel(application) {
    var state by mutableStateOf(DrawingState<DrawnStroke>())
        private set
    var loading by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var message by mutableStateOf<DrawMessage?>(null)
        private set

    /** The text box being typed, shown by the text field instead of the canvas. Committed to the history on commitText. */
    var editing by mutableStateOf<TextEdit?>(null)
        private set

    private var sessionKey: String? = null
    private var movingTextId: Int? = null
    private var moved = false
    private var erasing = false
    private var loadFailed = false

    /**
     * Opens a drawing session. Calling it again with the same [key], for example after rotation,
     * keeps the current drawing. [strokes] resolves the stored strokes to edit, or null for a blank page.
     */
    fun open(key: String, strokes: suspend () -> File?) {
        if (sessionKey == key) return
        sessionKey = key
        state = DrawingState()
        editing = null
        message = null
        saving = false
        loadFailed = false
        loading = true
        viewModelScope.launch {
            try {
                val file = strokes()
                if (file != null) {
                    val (loaded, texts) = withContext(Dispatchers.IO) { InkDrawing.loadDrawing(file) }
                    if (sessionKey == key) state = DrawingState(history = DrawingHistory(loaded, texts))
                }
            } catch (e: Exception) {
                if (sessionKey == key) {
                    // Saving a blank page would overwrite the stored drawing, so saving stays off.
                    loadFailed = true
                    message = DrawMessage.LOAD_FAILED
                }
            } finally {
                if (sessionKey == key) loading = false
            }
        }
    }

    /** Ends the session after the drawing was saved or thrown away. */
    fun close() {
        sessionKey = null
        state = DrawingState()
        editing = null
        loadFailed = false
        loading = false
        saving = false
        message = null
    }

    /** The stored drawing could not be written. The strokes stay on the canvas so the user can save again. */
    fun saveFailed() {
        message = DrawMessage.SAVE_FAILED
    }

    fun dismissMessage() {
        message = null
    }

    fun setTool(tool: DrawTool) {
        if (tool != DrawTool.TEXT) commitText()
        state = state.withTool(tool)
    }

    /** The color of the pen, and of the text box being edited. */
    fun setColor(colorArgb: Int) {
        state = state.withColor(colorArgb)
        editing = editing?.copy(colorArgb = colorArgb)
    }

    /** The width of the pen, and the size of the text box being edited. */
    fun setThick(thick: Boolean) {
        state = state.withThick(thick)
        editing = editing?.copy(sizeDp = state.settings.textSizeDp)
    }

    fun undo() {
        commitText()
        state = state.undone()
    }

    fun redo() {
        commitText()
        state = state.redone()
    }

    fun clear() {
        commitText()
        state = state.cleared()
    }

    /** A tap on empty canvas with the text tool: open a new box there. A tap while typing only finishes the typing. */
    fun tapText(x: Float, y: Float) {
        if (editing != null) {
            commitText()
            return
        }
        val hit = TextBoxes.hit(state.history.texts, x, y)
        if (hit != null) {
            editing = TextEdit(hit.id, hit.text, hit.x, hit.y, hit.sizeDp, hit.colorArgb)
        } else if (state.history.texts.size < TextBoxes.MAX_TEXTS) {
            val s = state.settings
            editing = TextEdit(null, "", x, y - s.textSizeDp / 2, s.textSizeDp, s.colorArgb)
        }
    }

    fun editText(text: String) {
        editing = editing?.copy(text = TextBoxes.clampText(text))
    }

    /** Puts the typed text on the page: a new box, a changed box, or a deleted box when the text was emptied. */
    fun commitText() {
        val edit = editing ?: return
        editing = null
        val id = edit.id
        state = if (id == null) {
            if (edit.text.isBlank()) state else state.textAdded(TextBox(nextTextId(), edit.text, edit.x, edit.y, edit.sizeDp, edit.colorArgb))
        } else if (edit.text.isBlank()) {
            state.textRemoved(id)
        } else {
            state.textUpdated(TextBox(id, edit.text, edit.x, edit.y, edit.sizeDp, edit.colorArgb))
        }
    }

    /** Removes the box being edited, or drops the new box that was never added. */
    fun deleteText() {
        val id = editing?.id
        editing = null
        if (id != null) state = state.textRemoved(id)
    }

    fun beginTextDrag(x: Float, y: Float) {
        commitText()
        movingTextId = TextBoxes.hit(state.history.texts, x, y)?.id
        moved = false
    }

    /** Moves the dragged box by a delta in dp. The whole drag is one undo step. */
    fun dragText(dx: Float, dy: Float) {
        val id = movingTextId ?: return
        state = state.textMoved(id, dx, dy, sameGesture = moved)
        moved = true
    }

    fun endTextDrag() {
        movingTextId = null
    }

    private fun nextTextId(): Int = (state.history.texts.maxOfOrNull { it.id } ?: 0) + 1

    /** Called by Ink with the strokes that were just finished. Must update state synchronously. */
    fun onStrokesFinished(strokes: List<Stroke>) {
        state = state.finished(strokes.map(InkDrawing::wrap))
    }

    fun beginErase() {
        commitText()
        erasing = false
    }

    /** Removes the strokes under the eraser at ([x], [y]) in dp. */
    fun eraseAt(x: Float, y: Float) {
        val hit = state.history.items.filter { InkDrawing.touches(it, x, y, ERASER_RADIUS_DP) }
        if (hit.isEmpty()) return
        state = state.erased(hit, sameGesture = erasing)
        erasing = true
    }

    /** Writes the PNG and the strokes to the cache and hands them to [onSaved]. */
    fun save(onSaved: (PendingDrawing) -> Unit) {
        commitText()
        if (saving || loading || loadFailed || !state.canSave) return
        saving = true
        message = null
        val strokes = state.history.items
        val texts = state.history.texts
        viewModelScope.launch {
            val drawing = try {
                withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, CACHE_DIR).apply { mkdirs() }
                    val png = File(dir, "${UUID.randomUUID()}.png")
                    val ink = DrawingFiles.sidecarOf(png)
                    try {
                        InkDrawing.exportPng(strokes, png, texts)
                        InkDrawing.save(strokes, ink, texts)
                    } catch (e: Exception) {
                        png.delete()
                        ink.delete()
                        throw e
                    }
                    PendingDrawing(png, ink)
                }
            } catch (e: Exception) {
                saving = false
                message = DrawMessage.SAVE_FAILED
                return@launch
            }
            saving = false
            onSaved(drawing)
        }
    }

    companion object {
        const val CACHE_DIR = "drawings"
        private const val ERASER_RADIUS_DP = 6f

        /** Deletes the cached copies of drawings once they are stored or abandoned. */
        fun clearCache(application: Application) {
            File(application.cacheDir, CACHE_DIR).deleteRecursively()
        }

        fun delete(drawing: PendingDrawing) {
            drawing.png.delete()
            drawing.strokes.delete()
        }
    }
}
