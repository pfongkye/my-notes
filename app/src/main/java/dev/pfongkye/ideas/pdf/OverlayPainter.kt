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
        is SignatureItem -> PageRect(item.x, item.y, item.x + item.size, item.y + SignatureGeometry.heightFor(item.size, item.aspect))
        is PenStrokeItem -> PenGeometry.bounds(item)
    }

    /** The topmost item of [page] within [slop] points of ([x], [y]), or null. Later items are on top. */
    fun hit(items: List<OverlayItem>, page: Int, x: Float, y: Float, slop: Float = 8f): OverlayItem? =
        items.lastOrNull {
            it.page == page && bounds(it).let { b -> x in (b.left - slop)..(b.right + slop) && y in (b.top - slop)..(b.bottom + slop) }
        }

    /**
     * Draws [items]. Signatures are looked up in [signatures]; one that is missing is drawn as a dashed placeholder,
     * so the preview shows the problem. With [strict] (the export) it throws [MissingSignatureException] instead, so the
     * placeholder can never be written into a saved PDF.
     */
    fun draw(canvas: Canvas, items: List<OverlayItem>, scale: Float, signatures: SignatureSource = SignatureSource.None, strict: Boolean = false) {
        for (item in items) {
            when (item) {
                is TextItem -> drawText(canvas, item, scale)
                is MarkItem -> drawMark(canvas, item, scale)
                is PenStrokeItem -> drawPen(canvas, item, scale)
                is SignatureItem -> {
                    val signature = signatures.get(item.signatureId)
                    if (signature != null) {
                        drawSignature(canvas, signature, item.x, item.y, item.size, item.ink.argb, scale)
                    } else if (strict) {
                        throw MissingSignatureException(listOf(item.label))
                    } else {
                        drawMissingSignature(canvas, item, scale)
                    }
                }
            }
        }
    }

    /**
     * Draws the strokes of [signature] with their top left corner at ([x], [y]) and a width of [width], both in page
     * points, on a transparent background: only the ink is painted, so printed text under it stays visible. The
     * preview, the saved PDF and the thumbnails all come through here.
     */
    fun drawSignature(canvas: Canvas, signature: Signature, x: Float, y: Float, width: Float, argb: Int, scale: Float) {
        val w = width * scale
        val h = SignatureGeometry.heightFor(width, signature.aspect) * scale
        val left = x * scale
        val top = y * scale
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = argb
            style = Paint.Style.STROKE
            strokeWidth = (width * SignatureGeometry.STROKE_SHARE).coerceAtLeast(SignatureGeometry.MIN_STROKE_PTS) * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (stroke in signature.strokes) {
            val count = stroke.size / 2
            if (count == 0) continue
            fun px(i: Int) = left + stroke[2 * i] * w
            fun py(i: Int) = top + stroke[2 * i + 1] * h
            if (count == 1) {
                canvas.drawPoint(px(0), py(0), paint)
                continue
            }
            val path = smoothPath(count, ::px, ::py)
            canvas.drawPath(path, paint)
        }
    }

    /**
     * A line through [count] samples. Curves through the midpoints of the samples give a smooth line from a
     * polyline. Signatures and pen strokes share this, so the preview and the saved PDF agree.
     */
    private fun smoothPath(count: Int, x: (Int) -> Float, y: (Int) -> Float): Path {
        val path = Path()
        path.moveTo(x(0), y(0))
        for (i in 1 until count - 1) {
            path.quadTo(x(i), y(i), (x(i) + x(i + 1)) / 2, (y(i) + y(i + 1)) / 2)
        }
        path.lineTo(x(count - 1), y(count - 1))
        return path
    }

    /** A freehand stroke: round caps and joins, a lone point is a dot. */
    private fun drawPen(canvas: Canvas, item: PenStrokeItem, scale: Float) {
        val count = item.points.size / 2
        if (count == 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = item.color.argb
            style = Paint.Style.STROKE
            strokeWidth = item.width * scale
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        fun px(i: Int) = item.points[2 * i] * scale
        fun py(i: Int) = item.points[2 * i + 1] * scale
        if (count == 1) canvas.drawPoint(px(0), py(0), paint) else canvas.drawPath(smoothPath(count, ::px, ::py), paint)
    }

    private fun drawMissingSignature(canvas: Canvas, item: SignatureItem, scale: Float) {
        val b = bounds(item)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFB3261E.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * scale
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f * scale, 3f * scale), 0f)
        }
        canvas.drawRect(b.left * scale, b.top * scale, b.right * scale, b.bottom * scale, paint)
        paint.style = Paint.Style.FILL
        paint.pathEffect = null
        paint.textSize = (b.height * 0.4f).coerceIn(6f, 24f) * scale
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("?", (b.left + b.right) / 2 * scale, (b.top + b.bottom) / 2 * scale + paint.textSize / 3, paint)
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
