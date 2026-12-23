package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.DEFAULT_MARK_SIZE
import dev.pfongkye.ideas.pdf.DEFAULT_TEXT_SIZE
import dev.pfongkye.ideas.pdf.FormChange
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.MAX_SIZE
import dev.pfongkye.ideas.pdf.MIN_SIZE
import dev.pfongkye.ideas.pdf.MarkItem
import dev.pfongkye.ideas.pdf.MarkKind
import dev.pfongkye.ideas.pdf.OverlayEditor
import dev.pfongkye.ideas.pdf.OverlayItem
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.TextItem
import dev.pfongkye.ideas.pdf.newOverlayId
import kotlin.math.max
import kotlin.math.min

/** Where a flat-form text goes, in displayed page points: [x], [y] is the top left of the text item. */
data class TextPlacement(val x: Float, val y: Float, val size: Float, val tight: Boolean)

/** A tick on a box: the top left corner and the side of the square. */
data class TickPlacement(val x: Float, val y: Float, val size: Float)

/**
 * The geometry of the items put on a flat form. Pure, in displayed page points (after /Rotate and the crop box, like the
 * rectangles of the targets and the sizes of the pages), so it does not need to know the rotation.
 */
object FillGeometry {
    /** Space between the end of the label and the text. */
    const val GAP = 3f

    /** Space kept before the next label of the row. */
    const val NEXT_GAP = 2f

    /** The text stays this far from the edge of the page. */
    const val EDGE = 6f

    /** Average width of a character of the page font, in em. It over-estimates a little, so a text is rather too small than over a label. */
    private const val CHAR_EM = 0.55f

    /** Height of a line, in em, like the painter's font metrics. */
    private const val LINE_EM = 1.2f

    fun textWidth(text: String, size: Float): Float = text.length * size * CHAR_EM

    fun lineHeight(size: Float): Float = size * LINE_EM

    /**
     * The place for [value] after the label of [target]: just right of the label, on its baseline, [wantedSize] points
     * or smaller (down to [MIN_SIZE]) so it ends before the next label of the row, which is the left edge of the nearest of
     * [others] on the same row or the end of the writing area, and inside the page. Null when the target has no writing
     * area. [tight] tells that it still does not fit, or that it was moved: the user should look at it.
     */
    fun placeText(target: FillTarget, value: String, wantedSize: Float, page: PageSize, others: List<PageRect>): TextPlacement? {
        val area = target.rect ?: return null
        val row = target.labelRect ?: area
        val startX = max(area.left, (target.labelRect?.right ?: area.left) + GAP)
        var limit = min(area.right, page.width - EDGE)
        others.filter { sameRow(it, row) && it.left >= startX }.minOfOrNull { it.left }?.let { limit = min(limit, it - NEXT_GAP) }
        val available = max(limit - startX, 0f)
        var size = wantedSize.coerceIn(MIN_SIZE, MAX_SIZE)
        var width = textWidth(value, size)
        if (width > available) {
            size = if (available <= 0f) MIN_SIZE else max(MIN_SIZE, size * available / width)
            width = textWidth(value, size)
        }
        var tight = width > available + 0.5f
        var x = startX
        if (x + width > page.width - EDGE) {
            x = max(0f, page.width - EDGE - width)
            tight = true
        }
        val height = lineHeight(size)
        val bottom = row.bottom
        val y = (bottom - height).coerceIn(0f, max(page.height - height, 0f))
        if (y != bottom - height) tight = true
        return TextPlacement(x, y, size, tight)
    }

    /** A tick centred on [box], a little larger than the box so it stays visible, and inside the page. */
    fun placeTick(box: PageRect, page: PageSize): TickPlacement {
        val side = (min(box.width, box.height) * 1.2f).coerceIn(8f, DEFAULT_MARK_SIZE)
        val cx = (box.left + box.right) / 2
        val cy = (box.top + box.bottom) / 2
        val x = (cx - side / 2).coerceIn(0f, max(page.width - side, 0f))
        val y = (cy - side / 2).coerceIn(0f, max(page.height - side, 0f))
        return TickPlacement(x, y, side)
    }

    /** Two rectangles are on the same row when they share at least half the height of the smaller one. */
    fun sameRow(a: PageRect, b: PageRect): Boolean {
        val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
        return overlap >= 0.5f * min(a.height, b.height) && overlap > 0f
    }
}

/**
 * Puts the accepted values on the form.
 *
 * - AcroForm targets go through [applyField] (the session, which remembers the edit): text, tick, choice. A box that is
 *   already ticked stays ticked.
 * - Flat targets become [TextItem]s next to the label and [MarkItem]s on the box of the chosen option, so they stay
 *   selectable, draggable and editable like any other item. A tick whose box was not found (or only guessed) is not placed
 *   and is named in the report. A text with no writing area is listed in the report, not placed.
 *
 * All the items go in with one [OverlayEditor.addAll], so one undo takes them all away and one redo brings them back. AcroForm values are not in that step: they go through the session, and the report counts them in [ApplyReport.fieldEdits].
 * Nothing here logs or keeps a value: the report is for the result sheet.
 */
class FillApplier(
    private val overlay: OverlayEditor,
    private val pageSize: (Int) -> PageSize,
    private val fields: suspend (Int) -> List<FormField>,
    private val applyField: suspend (FormField, FormChange) -> Boolean,
    /** The text size to use: 9 pt, or the last size the user chose. */
    private val textSize: () -> Float = { DEFAULT_TEXT_SIZE },
    private val newId: () -> String = ::newOverlayId,
) {
    suspend fun apply(accepted: List<ReviewItem>, allTargets: List<FillTarget>): ApplyReport {
        val created = mutableListOf<OverlayItem>()
        val skipped = mutableListOf<String>()
        val notPlaced = mutableListOf<NotPlaced>()
        var applied = 0
        var refused = 0
        var tight = 0
        var fieldEdits = 0
        val cache = mutableMapOf<Int, List<FormField>>()
        suspend fun fieldAt(page: Int, index: Int?): FormField? =
            if (index == null) null else cache.getOrPut(page) { fields(page) }.firstOrNull { it.index == index }

        for (item in accepted) {
            val target = item.target
            when (target.kind) {
                TargetKind.TEXT -> if (target.fieldIndex != null) {
                    val field = fieldAt(target.page, target.fieldIndex)
                    val limit = field?.maxLength ?: 0
                    val text = if (limit > 0) item.value.take(limit) else item.value
                    if (limit > 0 && item.value.length > limit) tight++
                    if (field != null && applyField(field, FormChange.SetText(text))) { applied++; fieldEdits++ } else refused++
                } else {
                    val others = allTargets.filter { it.page == target.page && it.id != target.id }.mapNotNull { it.labelRect }
                    val at = FillGeometry.placeText(target, item.value, textSize(), pageSize(target.page), others)
                    if (at == null) {
                        notPlaced += NotPlaced(target.label, item.value)
                    } else {
                        created += TextItem(newId(), target.page, at.x, at.y, at.size, item.value)
                        applied++
                        if (at.tight) tight++
                    }
                }
                TargetKind.CHOICE -> {
                    val field = fieldAt(target.page, target.fieldIndex)
                    val index = item.option ?: target.options.indexOfFirst { it.label == item.value }
                    if (field != null && index >= 0 && applyField(field, FormChange.SetChoice(listOf(index)))) { applied++; fieldEdits++ } else refused++
                }
                TargetKind.CHECK_GROUP -> {
                    val option = item.option?.let { target.options.getOrNull(it) }
                    if (option == null) {
                        refused++
                    } else if (option.fieldIndex != null) {
                        val field = fieldAt(target.page, option.fieldIndex)
                        if (field == null) refused++ else if (field.checked) applied++ else if (applyField(field, FormChange.Toggle)) { applied++; fieldEdits++ } else refused++
                    } else if (option.box != null && target.source != TargetSource.APPROXIMATE) {
                        val at = FillGeometry.placeTick(option.box, pageSize(target.page))
                        created += MarkItem(newId(), target.page, at.x, at.y, at.size, MarkKind.TICK)
                        applied++
                    } else {
                        skipped += target.label
                    }
                }
            }
        }
        overlay.addAll(created)
        return ApplyReport(applied, skipped, notPlaced, refused, tight, created.size, fieldEdits)
    }
}
