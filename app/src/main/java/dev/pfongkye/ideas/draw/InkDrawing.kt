package dev.pfongkye.ideas.draw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.ink.brush.Brush
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.ImmutableBox
import androidx.ink.geometry.ImmutableVec
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.min

/**
 * A finished stroke with the choices it was made with. Ink strokes do not say whether they came
 * from the pen or the highlighter, and that is needed to rebuild the brush when a drawing is
 * reopened. Compared by identity, so erasing and undo can tell strokes apart.
 */
class DrawnStroke(val stroke: Stroke, val tool: PenTool, val widthDp: Float)

/**
 * Where the drawing sits in the exported PNG. The bounds are in world units (dp). A world point
 * (x, y) lands at (x * [pxPerDp] + [translateXPx], y * [pxPerDp] + [translateYPx]) in the bitmap.
 */
data class ExportLayout(
    val widthPx: Int,
    val heightPx: Int,
    val pxPerDp: Float,
    val translateXPx: Float,
    val translateYPx: Float,
) {
    companion object {
        const val MARGIN_DP = 24f
        const val MIN_SIDE_PX = 256
        const val MAX_SIDE_PX = 2048
        const val PX_PER_DP = 2f

        fun of(left: Float, top: Float, right: Float, bottom: Float): ExportLayout {
            val widthUnits = right - left + 2 * MARGIN_DP
            val heightUnits = bottom - top + 2 * MARGIN_DP
            val scale = min(PX_PER_DP, MAX_SIDE_PX / max(widthUnits, heightUnits))
            val widthPx = max(MIN_SIDE_PX, (widthUnits * scale).toInt())
            val heightPx = max(MIN_SIDE_PX, (heightUnits * scale).toInt())
            // A drawing smaller than the minimum size is centered instead of pushed into a corner.
            return ExportLayout(
                widthPx = widthPx,
                heightPx = heightPx,
                pxPerDp = scale,
                translateXPx = -(left - MARGIN_DP) * scale + (widthPx - widthUnits * scale) / 2,
                translateYPx = -(top - MARGIN_DP) * scale + (heightPx - heightUnits * scale) / 2,
            )
        }
    }
}

/**
 * Everything that touches the native Ink library. World units are dp, so the same drawing looks
 * the same on every screen density and the PNG does not depend on the device.
 */
object InkDrawing {
    /** Smoothing tolerance in world units (dp). */
    private const val EPSILON = 0.1f

    fun brushFor(tool: PenTool, colorArgb: Int, widthDp: Float): Brush {
        val family = when (tool) {
            PenTool.PEN -> StockBrushes.marker()
            PenTool.HIGHLIGHTER -> StockBrushes.highlighter()
        }
        return Brush.createWithColorIntArgb(family, colorArgb, widthDp, EPSILON)
    }

    fun brushFor(settings: ToolSettings): Brush? = when (settings.tool) {
        DrawTool.PEN -> brushFor(PenTool.PEN, settings.strokeColorArgb, settings.widthDp)
        DrawTool.HIGHLIGHTER -> brushFor(PenTool.HIGHLIGHTER, settings.strokeColorArgb, settings.widthDp)
        DrawTool.ERASER, DrawTool.TEXT -> null
    }

    /** Wraps a finished Ink stroke. The tool is read from the brush family, so a tool change while the stroke was finishing cannot mislabel it. */
    fun wrap(stroke: Stroke): DrawnStroke {
        val tool = if (stroke.brush.family == StockBrushes.highlighter()) PenTool.HIGHLIGHTER else PenTool.PEN
        return DrawnStroke(stroke, tool, stroke.brush.size)
    }

    fun toRecords(strokes: List<DrawnStroke>): List<StrokeRecord> = strokes.map {
        val bytes = ByteArrayOutputStream().also { out -> it.stroke.inputs.encode(out) }.toByteArray()
        StrokeRecord(it.tool, it.stroke.brush.colorIntArgb, it.widthDp, bytes)
    }

    fun fromRecords(records: List<StrokeRecord>): List<DrawnStroke> = records.map {
        val inputs = StrokeInputBatch.decode(ByteArrayInputStream(it.inputs))
        DrawnStroke(Stroke(brushFor(it.tool, it.colorArgb, it.widthDp), inputs), it.tool, it.widthDp)
    }

    fun save(strokes: List<DrawnStroke>, file: File, texts: List<TextBox> = emptyList()) {
        file.outputStream().buffered().use { StrokeRecordCodec.encode(toRecords(strokes), it, texts) }
    }

    fun load(file: File): List<DrawnStroke> = loadDrawing(file).first

    /** The strokes and the text boxes of a stored drawing. */
    fun loadDrawing(file: File): Pair<List<DrawnStroke>, List<TextBox>> {
        val stored = file.inputStream().buffered().use { StrokeRecordCodec.decodeDrawing(it) }
        return fromRecords(stored.strokes) to stored.texts
    }

    /**
     * Draws [texts] with the same transform as [draw]: one world unit (dp) is [pxPerUnit] pixels,
     * and the box corner, font size and line height are all world units. [skipId] leaves out the
     * box that is being edited, because the text field draws it.
     */
    /** The width of the box in dp as the font draws it, the widest line. */
    fun measuredWidth(box: TextBox): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = box.sizeDp }
        return TextBoxes.lines(box.text).maxOf { paint.measureText(it) }
    }

    fun drawTexts(canvas: Canvas, texts: List<TextBox>, pxPerUnit: Float, skipId: Int? = null) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val saved = canvas.save()
        try {
            canvas.scale(pxPerUnit, pxPerUnit)
            texts.forEach { box ->
                if (box.id == skipId) return@forEach
                paint.color = box.colorArgb
                paint.textSize = box.sizeDp
                val lineHeight = box.sizeDp * TextBoxes.LINE_HEIGHT
                // Center the glyphs in the line, so the text sits where the text field shows it.
                val metrics = paint.fontMetrics
                val baseline = (lineHeight - (metrics.descent - metrics.ascent)) / 2 - metrics.ascent
                TextBoxes.lines(box.text).forEachIndexed { i, line ->
                    canvas.drawText(line, box.x, box.y + i * lineHeight + baseline, paint)
                }
            }
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    /**
     * Draws [strokes] on [canvas], where one world unit (dp) is [pxPerUnit] pixels.
     *
     * Ink does not apply the transform it is given to the canvas. It only uses the transform to
     * pick the right shading and anti-aliasing, and expects the caller to have set up the canvas
     * already. Without the canvas scale, strokes are painted with their dp values as pixels, which
     * puts them closer to the top-left corner and smaller by the screen density.
     */
    fun draw(canvas: Canvas, strokes: List<DrawnStroke>, pxPerUnit: Float, renderer: CanvasStrokeRenderer) {
        val transform = Matrix().apply { setScale(pxPerUnit, pxPerUnit) }
        val saved = canvas.save()
        try {
            canvas.scale(pxPerUnit, pxPerUnit)
            strokes.forEach { renderer.draw(canvas, it.stroke, transform) }
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    /** True when the eraser at ([x], [y]) in world units touches [stroke]. */
    fun touches(stroke: DrawnStroke, x: Float, y: Float, radius: Float): Boolean =
        stroke.stroke.shape.computeCoverageIsGreaterThan(
            ImmutableBox.fromCenterAndDimensions(ImmutableVec(x, y), 2 * radius, 2 * radius),
            coverageThreshold = 0f,
        )

    /**
     * Renders the strokes on white, cropped to the drawing plus a margin, and writes a PNG.
     * The longest side is limited to 2048 px so the file stays far below the 14 MB read limit.
     */
    fun exportPng(strokes: List<DrawnStroke>, file: File, texts: List<TextBox> = emptyList()) {
        require(strokes.isNotEmpty() || texts.isNotEmpty()) { "Nothing to export" }
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        strokes.forEach { drawn ->
            drawn.stroke.shape.computeBoundingBox()?.let {
                left = min(left, it.xMin)
                top = min(top, it.yMin)
                right = max(right, it.xMax)
                bottom = max(bottom, it.yMax)
            }
        }
        val strokeBounds = if (left > right) null else WorldBounds(left, top, right, bottom)
        val area = TextBoxes.exportBounds(strokeBounds, texts, ::measuredWidth) ?: WorldBounds(0f, 0f, 1f, 1f)
        left = area.left; top = area.top; right = area.right; bottom = area.bottom
        val layout = ExportLayout.of(left, top, right, bottom)
        val bitmap = createBitmap(layout.widthPx, layout.heightPx)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.translate(layout.translateXPx, layout.translateYPx)
            draw(canvas, strokes, layout.pxPerDp, CanvasStrokeRenderer.create())
            drawTexts(canvas, texts, layout.pxPerDp)
            file.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG encoding failed" } }
        } finally {
            bitmap.recycle()
        }
    }
}
