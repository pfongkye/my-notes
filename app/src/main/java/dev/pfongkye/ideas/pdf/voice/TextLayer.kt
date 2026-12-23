package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.PageGeometry
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.Pt
import kotlin.math.max
import kotlin.math.min

/**
 * A piece of the text layer of a page as the platform reports it. [bounds] has one box per character when its size equals
 * the text length, one box for the whole run when it has other sizes, and is empty when the platform gave no position.
 * What the platform returns for a run (a word, a line, a whole page) is not verified on a device, so everything that reads
 * a [TextRun] copes with all three shapes.
 */
data class TextRun(val text: String, val bounds: List<PageRect> = emptyList())

/** The text layer of a document, one page at a time. Implemented by the engine; tests use fakes. */
interface TextLayerSource {
    /** The text runs of [page] in reading order. Empty on a scan, or when the device cannot read text (before API 35). */
    suspend fun runs(page: Int): List<TextRun> = emptyList()

    /** Where [query] is on [page], in displayed page points. Empty when not found or not supported. */
    suspend fun search(page: Int, query: String): List<PageRect> = emptyList()
}

/** The space the platform reports text bounds in. Which one it is on a device is not verified (see docs/decisions.md). */
enum class TextBoundsSpace {
    /** Same as the widget rectangles: points from the top left of the page as displayed. The assumption. */
    DISPLAYED,

    /** PDF user space: crop box origin at the bottom left, y up, before /Rotate. */
    USER_SPACE,
}

object TextBounds {
    /**
     * [r] in displayed page points. In [TextBoundsSpace.USER_SPACE] the two corners of [r] (any order) are mapped with
     * [geometry], which handles the crop box origin and /Rotate.
     */
    fun toDisplayed(r: PageRect, space: TextBoundsSpace, geometry: PageGeometry?): PageRect {
        if (space == TextBoundsSpace.DISPLAYED || geometry == null) return r
        val a = geometry.userToDisplay(Pt(r.left, r.top))
        val b = geometry.userToDisplay(Pt(r.right, r.bottom))
        return PageRect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    /**
     * Whether [runs] bounds can be in displayed space of a page of [size]: not empty and inside the page with a small slack.
     * When a device reports another space, positions are dropped rather than put in the wrong place.
     */
    fun plausible(boxes: List<PageRect>, size: PageSize): Boolean {
        val slackX = size.width * 0.05f
        val slackY = size.height * 0.05f
        return boxes.all {
            it.left >= -slackX && it.top >= -slackY && it.right <= size.width + slackX && it.bottom <= size.height + slackY &&
                it.right >= it.left && it.bottom >= it.top
        }
    }
}

/** One visual line of a page: its text and, for each character, where it is (null when unknown). */
internal class TextLine(val text: String, val boxes: List<PageRect?>, val approximate: Boolean) {
    /** The union of the known boxes of the characters in [from] until [to], or null. */
    fun rect(from: Int, to: Int): PageRect? {
        var out: PageRect? = null
        for (i in from.coerceAtLeast(0) until to.coerceAtMost(boxes.size)) {
            val b = boxes[i] ?: continue
            out = out?.let { PageRect(min(it.left, b.left), min(it.top, b.top), max(it.right, b.right), max(it.bottom, b.bottom)) } ?: b
        }
        return out
    }

    val positioned: Boolean get() = boxes.any { it != null }
}

internal object LineBuilder {
    private class Piece(val text: String, val boxes: List<PageRect?>, val approximate: Boolean) {
        val first: PageRect? get() = boxes.firstOrNull { it != null }
        val last: PageRect? get() = boxes.lastOrNull { it != null }
        val top get() = boxes.filterNotNull().minOf { it.top }
        val bottom get() = boxes.filterNotNull().maxOf { it.bottom }
    }

    /** Lines of [runs]. Bounds outside the page are dropped, so a run in another space is read without positions. */
    fun build(runs: List<TextRun>, size: PageSize): List<TextLine> {
        val pieces = runs.flatMap { pieces(it, size) }.filter { it.text.isNotBlank() }
        if (pieces.isEmpty()) return emptyList()
        // Without a position for every piece the reading order of the platform is the only order there is.
        if (pieces.any { it.boxes.all { b -> b == null } }) return pieces.map { TextLine(it.text, it.boxes, it.approximate) }
        return group(pieces)
    }

    private fun pieces(run: TextRun, size: PageSize): List<Piece> {
        val text = run.text.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return emptyList()
        val usable = run.bounds.takeIf { it.isNotEmpty() && TextBounds.plausible(it, size) }.orEmpty()
        val lines = text.split('\n')
        var offset = 0
        val whole = usable.takeIf { it.size != text.length && it.isNotEmpty() }?.let { union(it) }
        return lines.mapIndexed { li, line ->
            val start = offset
            offset += line.length + 1
            val boxes: List<PageRect?>
            var approximate = false
            when {
                usable.size == text.length -> boxes = usable.subList(start, start + line.length)
                whole != null -> {
                    approximate = true
                    val bandTop = whole.top + whole.height * li / lines.size
                    val bandBottom = whole.top + whole.height * (li + 1) / lines.size
                    val w = whole.width / max(line.length, 1)
                    boxes = List(line.length) { PageRect(whole.left + w * it, bandTop, whole.left + w * (it + 1), bandBottom) }
                }
                else -> boxes = List(line.length) { null }
            }
            Piece(line, boxes, approximate)
        }
    }

    private fun union(boxes: List<PageRect>) = PageRect(boxes.minOf { it.left }, boxes.minOf { it.top }, boxes.maxOf { it.right }, boxes.maxOf { it.bottom })

    private fun group(pieces: List<Piece>): List<TextLine> {
        val sorted = pieces.sortedBy { (it.top + it.bottom) / 2 }
        val rows = mutableListOf<MutableList<Piece>>()
        for (p in sorted) {
            val row = rows.lastOrNull()
            if (row != null && overlaps(row, p)) row += p else rows += mutableListOf(p)
        }
        return rows.flatMap { row ->
            val ordered = row.sortedBy { it.first!!.left }
            // A wide empty gap is the writing space of a field: what follows is another item of the row, not the same text.
            val segments = mutableListOf<MutableList<Piece>>()
            for (p in ordered) {
                val current = segments.lastOrNull()
                val prev = current?.last()
                val height = max(p.bottom - p.top, 1f)
                if (current != null && prev != null && p.first!!.left - prev.last!!.right > SEGMENT_GAP * height) segments += mutableListOf(p) else if (current != null) current += p else segments += mutableListOf(p)
            }
            segments.map { segment -> join(segment) }
        }
    }

    /** A gap of this many line heights between two pieces of a row starts a new item. */
    private const val SEGMENT_GAP = 2.5f

    private fun join(ordered: List<Piece>): TextLine {
        val text = StringBuilder()
        val boxes = ArrayList<PageRect?>()
        var previous: Piece? = null
        for (p in ordered) {
            if (previous != null) {
                val gap = p.first!!.left - previous.last!!.right
                val height = max(p.bottom - p.top, 1f)
                if (gap > 0.25f * height && !previous.text.last().isWhitespace() && !p.text.first().isWhitespace()) {
                    text.append(' ')
                    boxes += null
                }
            }
            text.append(p.text)
            boxes += p.boxes
            previous = p
        }
        return TextLine(text.toString(), boxes, ordered.any { it.approximate })
    }

    private fun overlaps(row: List<Piece>, p: Piece): Boolean {
        val top = row.minOf { it.top }
        val bottom = row.maxOf { it.bottom }
        val overlap = min(bottom, p.bottom) - max(top, p.top)
        val smaller = min(bottom - top, p.bottom - p.top)
        return smaller > 0 && overlap >= 0.5f * smaller
    }
}
