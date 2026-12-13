package dev.pfongkye.ideas.draw

/** The drawing tools. */
enum class DrawTool { PEN, HIGHLIGHTER, ERASER }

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

    /** The highlighter is drawn translucent, so text under it stays readable. */
    val strokeColorArgb: Int
        get() = if (tool == DrawTool.HIGHLIGHTER) (colorArgb and 0x00FFFFFF) or HIGHLIGHT_ALPHA else colorArgb

    private companion object {
        const val HIGHLIGHT_ALPHA = 0x66000000
    }
}

/**
 * The strokes on the page with undo and redo. Each change is a snapshot, so undo also brings back
 * erased strokes and a cleared page. Starting a new change drops the redo steps.
 */
data class DrawingHistory<T>(
    val items: List<T> = emptyList(),
    private val undoStack: List<List<T>> = emptyList(),
    private val redoStack: List<List<T>> = emptyList(),
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    private fun changed(next: List<T>) =
        if (next == items) this else DrawingHistory(next, undoStack + listOf(items), emptyList())

    fun add(added: List<T>): DrawingHistory<T> = if (added.isEmpty()) this else changed(items + added)

    /**
     * Removes strokes. With [extendLast] the removal joins the previous history step instead of
     * starting one, so a drag of the eraser across many strokes is a single undo.
     */
    fun remove(removed: Collection<T>, extendLast: Boolean = false): DrawingHistory<T> {
        val next = items.filterNot { it in removed }
        if (next.size == items.size) return this
        return if (extendLast && canUndo) DrawingHistory(next, undoStack, emptyList()) else changed(next)
    }

    fun clear(): DrawingHistory<T> = changed(emptyList())

    fun undo(): DrawingHistory<T> =
        if (!canUndo) this else DrawingHistory(undoStack.last(), undoStack.dropLast(1), redoStack + listOf(items))

    fun redo(): DrawingHistory<T> =
        if (!canRedo) this else DrawingHistory(redoStack.last(), undoStack + listOf(items), redoStack.dropLast(1))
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
    val canSave: Boolean get() = history.items.isNotEmpty()

    fun withTool(tool: DrawTool) = copy(settings = settings.copy(tool = tool))

    fun withColor(colorArgb: Int) =
        copy(settings = settings.copy(colorArgb = colorArgb, tool = if (settings.tool == DrawTool.ERASER) DrawTool.PEN else settings.tool))

    fun withThick(thick: Boolean) = copy(settings = settings.copy(thick = thick))

    fun finished(strokes: List<T>) = copy(history = history.add(strokes), dirty = true)

    /** [sameGesture] is true for every touch of an eraser drag after the first one that removed something. */
    fun erased(strokes: Collection<T>, sameGesture: Boolean = false) =
        copy(history = history.remove(strokes, extendLast = sameGesture), dirty = true)

    fun undone() = copy(history = history.undo(), dirty = true)

    fun redone() = copy(history = history.redo(), dirty = true)

    fun cleared() = copy(history = history.clear(), dirty = true)
}
