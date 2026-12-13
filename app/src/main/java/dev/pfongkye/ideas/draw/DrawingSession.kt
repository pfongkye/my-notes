package dev.pfongkye.ideas.draw

/** The drawing tools. */
enum class DrawTool { PEN, HIGHLIGHTER, ERASER, TEXT }

/** Pen colors. Black first, as the default. */
val DRAW_COLORS: List<Int> = listOf(0xFF000000.toInt(), 0xFFD32F2F.toInt(), 0xFF1976D2.toInt(), 0xFF388E3C.toInt(), 0xFFF9A825.toInt())

/** Tool, color and width choice. Widths are in dp, so a drawing looks the same on every density. */
data class ToolSettings(
    val tool: DrawTool = DrawTool.PEN,
    val colorArgb: Int = DRAW_COLORS.first(),
    val thick: Boolean = false,
) {
    val widthDp: Float
        get() = when (tool) {
            DrawTool.HIGHLIGHTER -> if (thick) 28f else 16f
            else -> if (thick) 8f else 3f
        }

    /** Font size of new text and of the selected text box, in dp. */
    val textSizeDp: Float
        get() = if (thick) TextBoxes.LARGE_SIZE_DP else TextBoxes.SMALL_SIZE_DP

    /** The highlighter is drawn translucent, so text under it stays readable. */
    val strokeColorArgb: Int
        get() = if (tool == DrawTool.HIGHLIGHTER) (colorArgb and 0x00FFFFFF) or HIGHLIGHT_ALPHA else colorArgb

    private companion object {
        const val HIGHLIGHT_ALPHA = 0x66000000
    }
}

/** One step of the history: the strokes and the text boxes on the page. */
data class PageSnapshot<T>(val items: List<T>, val texts: List<TextBox>)

/**
 * The strokes and text boxes on the page with undo and redo. Each change is a snapshot, so undo also
 * brings back erased strokes, deleted text and a cleared page. Starting a new change drops the redo steps.
 */
data class DrawingHistory<T>(
    val items: List<T> = emptyList(),
    val texts: List<TextBox> = emptyList(),
    private val undoStack: List<PageSnapshot<T>> = emptyList(),
    private val redoStack: List<PageSnapshot<T>> = emptyList(),
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun changed(next: List<T>, nextTexts: List<TextBox> = texts) =
        if (next == items && nextTexts == texts) this
        else DrawingHistory(next, nextTexts, undoStack + listOf(PageSnapshot(items, texts)), emptyList())

    fun add(added: List<T>): DrawingHistory<T> = if (added.isEmpty()) this else changed(items + added)

    /**
     * Removes strokes. With [extendLast] the removal joins the previous history step instead of
     * starting one, so a drag of the eraser across many strokes is a single undo.
     */
    fun remove(removed: Collection<T>, extendLast: Boolean = false): DrawingHistory<T> {
        val next = items.filterNot { it in removed }
        if (next.size == items.size) return this
        return if (extendLast && canUndo) DrawingHistory(next, texts, undoStack, emptyList()) else changed(next)
    }

    /** Adds a text box. Ignored beyond [TextBoxes.MAX_TEXTS] boxes. */
    fun addText(box: TextBox): DrawingHistory<T> =
        if (texts.size >= TextBoxes.MAX_TEXTS) this else changed(items, texts + box)

    /** Replaces the box with the same id (edit, resize or recolor). */
    fun updateText(box: TextBox): DrawingHistory<T> = changed(items, texts.map { if (it.id == box.id) box else it })

    /**
     * Moves a box. With [extendLast] the move joins the previous history step, so a drag with
     * many small moves is one undo.
     */
    fun moveText(id: Int, dx: Float, dy: Float, extendLast: Boolean = false): DrawingHistory<T> {
        if (texts.none { it.id == id }) return this
        val next = texts.map { if (it.id == id) TextBoxes.move(it, dx, dy) else it }
        return if (extendLast && canUndo) DrawingHistory(items, next, undoStack, emptyList()) else changed(items, next)
    }

    fun removeText(id: Int): DrawingHistory<T> = changed(items, texts.filterNot { it.id == id })

    fun clear(): DrawingHistory<T> = changed(emptyList(), emptyList())

    fun undo(): DrawingHistory<T> =
        if (!canUndo) this else undoStack.last().let {
            DrawingHistory(it.items, it.texts, undoStack.dropLast(1), redoStack + listOf(PageSnapshot(items, texts)))
        }

    fun redo(): DrawingHistory<T> =
        if (!canRedo) this else redoStack.last().let {
            DrawingHistory(it.items, it.texts, undoStack + listOf(PageSnapshot(items, texts)), redoStack.dropLast(1))
        }
}

/**
 * Screen state of the canvas: the history and the tool settings. Generic over the stroke type so
 * it runs without the native Ink library in unit tests.
 */
data class DrawingState<T>(
    val history: DrawingHistory<T> = DrawingHistory(),
    val settings: ToolSettings = ToolSettings(),
    /** Strokes were changed since the drawing was opened, so leaving needs a confirmation. */
    val dirty: Boolean = false,
) {
    val canSave: Boolean get() = history.items.isNotEmpty() || history.texts.isNotEmpty()

    fun withTool(tool: DrawTool) = copy(settings = settings.copy(tool = tool))

    fun withColor(colorArgb: Int) =
        copy(settings = settings.copy(colorArgb = colorArgb, tool = if (settings.tool == DrawTool.ERASER) DrawTool.PEN else settings.tool))

    fun withThick(thick: Boolean) = copy(settings = settings.copy(thick = thick))

    fun finished(strokes: List<T>) = copy(history = history.add(strokes), dirty = true)

    /** [sameGesture] is true for every touch of an eraser drag after the first one that removed something. */
    fun erased(strokes: Collection<T>, sameGesture: Boolean = false) =
        copy(history = history.remove(strokes, extendLast = sameGesture), dirty = true)

    fun textAdded(box: TextBox) = copy(history = history.addText(box), dirty = true)

    fun textUpdated(box: TextBox) = copy(history = history.updateText(box), dirty = true)

    fun textMoved(id: Int, dx: Float, dy: Float, sameGesture: Boolean) =
        copy(history = history.moveText(id, dx, dy, sameGesture), dirty = true)

    fun textRemoved(id: Int) = copy(history = history.removeText(id), dirty = true)

    fun undone() = copy(history = history.undo(), dirty = true)

    fun redone() = copy(history = history.redo(), dirty = true)

    fun cleared() = copy(history = history.clear(), dirty = true)
}
