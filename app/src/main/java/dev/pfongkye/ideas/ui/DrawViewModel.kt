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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Why the drawing screen is showing a message. */
enum class DrawMessage { LOAD_FAILED, SAVE_FAILED }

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

    private var sessionKey: String? = null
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
        message = null
        saving = false
        loadFailed = false
        loading = true
        viewModelScope.launch {
            try {
                val file = strokes()
                if (file != null) {
                    val loaded = withContext(Dispatchers.IO) { InkDrawing.load(file) }
                    if (sessionKey == key) state = DrawingState(history = DrawingHistory(loaded))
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
        state = state.withTool(tool)
    }

    fun setColor(colorArgb: Int) {
        state = state.withColor(colorArgb)
    }

    fun setThick(thick: Boolean) {
        state = state.withThick(thick)
    }

    fun undo() {
        state = state.undone()
    }

    fun redo() {
        state = state.redone()
    }

    fun clear() {
        state = state.cleared()
    }

    /** Called by Ink with the strokes that were just finished. Must update state synchronously. */
    fun onStrokesFinished(strokes: List<Stroke>) {
        state = state.finished(strokes.map(InkDrawing::wrap))
    }

    fun beginErase() {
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
        if (saving || loading || loadFailed || !state.canSave) return
        saving = true
        message = null
        val strokes = state.history.items
        viewModelScope.launch {
            val drawing = try {
                withContext(Dispatchers.IO) {
                    val dir = File(getApplication<Application>().cacheDir, CACHE_DIR).apply { mkdirs() }
                    val png = File(dir, "${UUID.randomUUID()}.png")
                    val ink = DrawingFiles.sidecarOf(png)
                    try {
                        InkDrawing.exportPng(strokes, png)
                        InkDrawing.save(strokes, ink)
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
