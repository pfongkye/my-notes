package dev.pfongkye.ideas.draw

import kotlin.math.max
import kotlin.math.min

/**
 * A piece of text on the page. [x] and [y] are the top-left corner and [sizeDp] the font size, in
 * dp world units like the strokes. [id] tells boxes apart for editing and is not stored in the file.
 */
data class TextBox(
    val id: Int,
    val text: String,
    val x: Float,
    val y: Float,
    val sizeDp: Float,
    val colorArgb: Int,
)

/** A rectangle in world units. */
data class WorldBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun union(other: WorldBounds) =
        WorldBounds(min(left, other.left), min(top, other.top), max(right, other.right), max(bottom, other.bottom))

    fun contains(px: Float, py: Float) = px in left..right && py in top..bottom
}

/** Pure text box math, shared by the screen, the export and the tests. */
object TextBoxes {
    const val SMALL_SIZE_DP = 18f
    const val LARGE_SIZE_DP = 32f
    const val MAX_TEXTS = 200
    const val MAX_TEXT_CHARS = 1000
    const val MIN_SIZE_DP = 4f
    const val MAX_SIZE_DP = 200f

    /** Line height as a multiple of the font size. */
    const val LINE_HEIGHT = 1.2f

    /** Average glyph width as a multiple of the font size. A slightly generous estimate of a sans-serif face. */
    const val GLYPH_WIDTH = 0.6f

    /** The smallest touch target of an empty or tiny box, in dp. */
    const val MIN_TOUCH_DP = 32f

    fun lines(text: String): List<String> = text.split('\n')

    fun clampText(text: String): String = if (text.length > MAX_TEXT_CHARS) text.take(MAX_TEXT_CHARS) else text

    /** Full-width scripts and emoji are about one font size wide, not [GLYPH_WIDTH]. */
    private fun isWide(cp: Int) = cp >= 0x2E80 || cp in 0x1100..0x11FF

    private fun lineWidthEm(line: String): Float {
        var em = 0f
        var i = 0
        while (i < line.length) {
            val cp = line.codePointAt(i)
            em += if (isWide(cp)) 1f else GLYPH_WIDTH
            i += Character.charCount(cp)
        }
        return em
    }

    /** An estimate of the drawn width. The export measures the real font instead. */
    fun widthOf(box: TextBox): Float = lines(box.text).maxOf { lineWidthEm(it) } * box.sizeDp

    fun heightOf(box: TextBox): Float = lines(box.text).size * box.sizeDp * LINE_HEIGHT

    fun bounds(box: TextBox, width: Float = widthOf(box)) = WorldBounds(box.x, box.y, box.x + width, box.y + heightOf(box))

    /** Bounds grown to the touch target size, used for hit testing. */
    fun touchBounds(box: TextBox): WorldBounds {
        val b = bounds(box)
        return b.copy(right = max(b.right, b.left + MIN_TOUCH_DP), bottom = max(b.bottom, b.top + MIN_TOUCH_DP))
    }

    /** The topmost (last) box under the point, or null. */
    fun hit(boxes: List<TextBox>, x: Float, y: Float): TextBox? = boxes.lastOrNull { touchBounds(it).contains(x, y) }

    fun move(box: TextBox, dx: Float, dy: Float) = box.copy(x = box.x + dx, y = box.y + dy)

    /** The export area: [strokes] (null when there are none) grown by the text boxes. Null when the page is empty. */
    fun exportBounds(
        strokes: WorldBounds?,
        boxes: List<TextBox>,
        width: (TextBox) -> Float = ::widthOf,
    ): WorldBounds? =
        boxes.filter { it.text.isNotBlank() }.fold(strokes) { acc, box ->
            val b = bounds(box, width(box))
            acc?.union(b) ?: b
        }
}
