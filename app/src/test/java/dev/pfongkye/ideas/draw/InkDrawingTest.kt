package dev.pfongkye.ideas.draw

import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.brush.InputToolType
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNoException
import org.junit.Test

/**
 * Round trip through the real Ink library. Ink loads a native library that is only packaged for
 * Android ABIs, so on a host JVM this test is skipped (UnsatisfiedLinkError) and only runs where
 * the native code can load.
 */
class InkDrawingTest {
    @Test
    fun strokesSurviveTheRecordRoundTrip() {
        val drawn = try {
            val inputs = MutableStrokeInputBatch()
            listOf(0f to 0f, 10f to 5f, 20f to 20f).forEachIndexed { i, (x, y) ->
                inputs.add(InputToolType.STYLUS, x, y, i * 10L)
            }
            val brush = InkDrawing.brushFor(PenTool.PEN, 0xFFD32F2F.toInt(), 3f)
            DrawnStroke(Stroke(brush, inputs), PenTool.PEN, 3f)
        } catch (e: LinkageError) {
            assumeNoException("Ink native library is not available on the host JVM", e)
            return
        }
        val records = InkDrawing.toRecords(listOf(drawn))
        val restored = InkDrawing.fromRecords(StrokeRecordCodec.fromBytes(StrokeRecordCodec.toBytes(records))).single()
        assertEquals(drawn.stroke.inputs.size, restored.stroke.inputs.size)
        assertEquals(drawn.stroke.brush.colorIntArgb, restored.stroke.brush.colorIntArgb)
        assertEquals(PenTool.PEN, restored.tool)
    }
}
