package dev.pfongkye.ideas.draw

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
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
 * Everything that touches the native Ink library. World units are dp, so the same drawing looks
 * the same on every screen density and the PNG does not depend on the device.
 */
object InkDrawing {
    /** Smoothing tolerance in world units (dp). */
    private const val EPSILON = 0.1f
    private const val EXPORT_MARGIN_DP = 24f
    private const val EXPORT_MIN_SIDE_PX = 256
    private const val EXPORT_MAX_SIDE_PX = 2048
    private const val EXPORT_PX_PER_DP = 2f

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
        DrawTool.ERASER -> null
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

    fun save(strokes: List<DrawnStroke>, file: File) {
        file.outputStream().buffered().use { StrokeRecordCodec.encode(toRecords(strokes), it) }
    }

    fun load(file: File): List<DrawnStroke> =
        fromRecords(file.inputStream().buffered().use { StrokeRecordCodec.decode(it) })

    /** Draws [strokes] on [canvas], where one world unit (dp) is [pxPerUnit] pixels. */
    fun draw(canvas: Canvas, strokes: List<DrawnStroke>, pxPerUnit: Float, renderer: CanvasStrokeRenderer) {
        val transform = Matrix().apply { setScale(pxPerUnit, pxPerUnit) }
        strokes.forEach { renderer.draw(canvas, it.stroke, transform) }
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
    fun exportPng(strokes: List<DrawnStroke>, file: File) {
        require(strokes.isNotEmpty()) { "Nothing to export" }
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
        if (left > right) {
            left = 0f; top = 0f; right = 1f; bottom = 1f
        }
        val widthUnits = right - left + 2 * EXPORT_MARGIN_DP
        val heightUnits = bottom - top + 2 * EXPORT_MARGIN_DP
        val scale = min(EXPORT_PX_PER_DP, EXPORT_MAX_SIDE_PX / max(widthUnits, heightUnits))
        val widthPx = max(EXPORT_MIN_SIDE_PX, (widthUnits * scale).toInt())
        val heightPx = max(EXPORT_MIN_SIDE_PX, (heightUnits * scale).toInt())
        val bitmap = createBitmap(widthPx, heightPx)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            canvas.translate(-(left - EXPORT_MARGIN_DP) * scale, -(top - EXPORT_MARGIN_DP) * scale)
            draw(canvas, strokes, scale, CanvasStrokeRenderer.create())
            file.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "PNG encoding failed" } }
        } finally {
            bitmap.recycle()
        }
    }
}
