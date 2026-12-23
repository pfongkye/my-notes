package dev.pfongkye.ideas.pdf

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.util.UUID

enum class MarkKind { TICK, CROSS }

/**
 * Something the user put on a page in flat mode. [x] and [y] are the top left corner in page points, with the origin
 * at the top left of the page as displayed (see [PageGeometry]). [size] is the font size of a text, or the side of
 * the square of a mark, in points.
 */
@Serializable
sealed interface OverlayItem {
    val id: String
    val page: Int
    val x: Float
    val y: Float
    val size: Float

    fun movedTo(x: Float, y: Float): OverlayItem
    fun withSize(size: Float): OverlayItem
}

@Serializable
@SerialName("text")
data class TextItem(
    override val id: String,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    override val size: Float,
    val text: String,
) : OverlayItem {
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun withSize(size: Float) = copy(size = size.coerceIn(MIN_SIZE, MAX_SIZE))
}

@Serializable
@SerialName("mark")
data class MarkItem(
    override val id: String,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    override val size: Float,
    val kind: MarkKind,
) : OverlayItem {
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun withSize(size: Float) = copy(size = size.coerceIn(MIN_SIZE, MAX_SIZE))
}

/** The colors a signature can have on the page. */
enum class SignatureInk(val argb: Int) {
    BLACK(0xFF101828.toInt()),
    BLUE(0xFF1A3FA8.toInt()),
}

/**
 * A saved signature placed on a page. [size] is its width in points and the height follows from [aspect], so the
 * ratio is locked. Only the id of the signature is stored here, never its strokes: `overlay.json` sits in the PDF
 * folder that a backup copies, and signatures stay out of the backup (see [SignatureStore]). [label] is the name at
 * the time of placing, used in the message when the signature is no longer stored.
 */
@Serializable
@SerialName("signature")
data class SignatureItem(
    override val id: String,
    override val page: Int,
    override val x: Float,
    override val y: Float,
    override val size: Float,
    val signatureId: String,
    val label: String,
    val aspect: Float,
    val ink: SignatureInk = SignatureInk.BLACK,
) : OverlayItem {
    override fun movedTo(x: Float, y: Float) = copy(x = x, y = y)
    override fun withSize(size: Float) = copy(size = size.coerceIn(SignatureGeometry.MIN_WIDTH, SignatureGeometry.MAX_WIDTH))
}

const val MIN_SIZE = 6f
const val MAX_SIZE = 72f
/** Printed labels of school forms are 7 to 8 pt, so 9 pt text fits on the lines next to them. */
const val DEFAULT_TEXT_SIZE = 9f
const val DEFAULT_MARK_SIZE = 14f

/** A form edit remembered so that it can be replayed when the document is opened again (process death, rotation). */
@Serializable
data class FormEditEntry(
    val page: Int,
    val widgetIndex: Int,
    /** "text", "toggle" or "choice". */
    val kind: String,
    val text: String = "",
    val indices: List<Int> = emptyList(),
)

/** What `overlay.json` holds: the flat-mode items and the form edits. */
@Serializable
data class OverlayFile(val items: List<OverlayItem> = emptyList(), val formEdits: List<FormEditEntry> = emptyList())

object OverlayJson {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(file: OverlayFile): String = json.encodeToString(file)

    /** An unreadable file means no edits rather than a crash. */
    fun decode(text: String?): OverlayFile =
        if (text.isNullOrBlank()) OverlayFile() else runCatching { json.decodeFromString<OverlayFile>(text) }.getOrDefault(OverlayFile())
}

/** The items of a document with undo and redo. History is kept in memory only. */
class OverlayEditor(initial: List<OverlayItem> = emptyList(), private val maxHistory: Int = 100) {
    private val _items = MutableStateFlow(initial)
    val items: StateFlow<List<OverlayItem>> = _items

    private val undoStack = ArrayDeque<List<OverlayItem>>()
    private val redoStack = ArrayDeque<List<OverlayItem>>()
    private val _canUndo = MutableStateFlow(false)
    private val _canRedo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo
    val canRedo: StateFlow<Boolean> = _canRedo

    /** Remembers the current items as one undo step. Call once at the start of a drag or a size change. */
    fun checkpoint() {
        undoStack.addLast(_items.value)
        while (undoStack.size > maxHistory) undoStack.removeFirst()
        redoStack.clear()
        publish()
    }

    fun add(item: OverlayItem) {
        checkpoint()
        _items.value = _items.value + item
    }

    /** Adds all [items] as one undo step: one undo removes them all, one redo brings them back. */
    fun addAll(items: List<OverlayItem>) {
        if (items.isEmpty()) return
        checkpoint()
        _items.value = _items.value + items
    }

    /** Replaces the item with the same id. With [record] false no undo step is made (use after [checkpoint] while dragging). */
    fun replace(item: OverlayItem, record: Boolean = true) {
        if (_items.value.none { it.id == item.id }) return
        if (record) checkpoint()
        _items.value = _items.value.map { if (it.id == item.id) item else it }
    }

    fun remove(id: String) {
        if (_items.value.none { it.id == id }) return
        checkpoint()
        _items.value = _items.value.filterNot { it.id == id }
    }

    fun undo() {
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(_items.value)
        _items.value = previous
        publish()
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(_items.value)
        _items.value = next
        publish()
    }

    private fun publish() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }
}

fun newOverlayId(): String = UUID.randomUUID().toString()

/** Today as the forms in French ask for it: 05/03/2026. */
fun formatFrenchDate(date: LocalDate): String =
    "%02d/%02d/%04d".format(date.dayOfMonth, date.monthValue, date.year)
