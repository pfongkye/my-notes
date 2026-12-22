package dev.pfongkye.ideas.pdf

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface

/**
 * Draws overlay items. The screen preview and the saved PDF use this same code, so what the user sees is what gets
 * saved. All coordinates are page points; [scale] turns points into canvas units.
 */
object OverlayPainter {
    private const val INK = 0xFF101828.toInt()

    private fun textPaint(sizePts: Float, scale: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = INK
        typeface = Typeface.SANS_SERIF
        textSize = sizePts * scale
    }

    fun lines(text: String): List<String> = text.split('\n')

    /** The area an item covers, in page points. */
    fun bounds(item: OverlayItem): PageRect = when (item) {
        is TextItem -> {
            val paint = textPaint(item.size, 1f)
            val lineHeight = paint.fontMetrics.let { it.descent - it.ascent }
            val width = lines(item.text).maxOf { paint.measureText(it) }.coerceAtLeast(item.size / 2)
            PageRect(item.x, item.y, item.x + width, item.y + lineHeight * lines(item.text).size)
        }
        is MarkItem -> PageRect(item.x, item.y, item.x + item.size, item.y + item.size)
    }

    /** The topmost item of [page] within [slop] points of ([x], [y]), or null. Later items are on top. */
    fun hit(items: List<OverlayItem>, page: Int, x: Float, y: Float, slop: Float = 8f): OverlayItem? =
        items.lastOrNull {
            it.page == page && bounds(it).let { b -> x in (b.left - slop)..(b.right + slop) && y in (b.top - slop)..(b.bottom + slop) }
        }

    fun draw(canvas: Canvas, items: List<OverlayItem>, scale: Float) {
        for (item in items) {
            when (item) {
                is TextItem -> drawText(canvas, item, scale)
                is MarkItem -> drawMark(canvas, item, scale)
            }
        }
    }

    private fun drawText(canvas: Canvas, item: TextItem, scale: Float) {
        val paint = textPaint(item.size, scale)
        val metrics = paint.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent
        lines(item.text).forEachIndexed { i, line ->
            canvas.drawText(line, item.x * scale, item.y * scale - metrics.ascent + i * lineHeight, paint)
        }
    }

    private fun drawMark(canvas: Canvas, item: MarkItem, scale: Float) {
        val side = item.size * scale
        val left = item.x * scale
        val top = item.y * scale
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = INK
            style = Paint.Style.STROKE
            strokeWidth = side * 0.12f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        when (item.kind) {
            MarkKind.TICK -> {
                path.moveTo(left + side * 0.12f, top + side * 0.55f)
                path.lineTo(left + side * 0.40f, top + side * 0.85f)
                path.lineTo(left + side * 0.90f, top + side * 0.15f)
            }
            MarkKind.CROSS -> {
                path.moveTo(left + side * 0.15f, top + side * 0.15f)
                path.lineTo(left + side * 0.85f, top + side * 0.85f)
                path.moveTo(left + side * 0.85f, top + side * 0.15f)
                path.lineTo(left + side * 0.15f, top + side * 0.85f)
            }
        }
        canvas.drawPath(path, paint)
    }
}
