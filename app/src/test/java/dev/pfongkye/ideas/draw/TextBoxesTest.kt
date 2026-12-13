package dev.pfongkye.ideas.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException

class TextBoxesTest {
    private fun box(id: Int = 1, text: String = "Hello", x: Float = 100f, y: Float = 50f, size: Float = 20f) =
        TextBox(id, text, x, y, size, 0xFF1976D2.toInt())

    private fun records() = listOf(StrokeRecord(PenTool.PEN, 0xFF000000.toInt(), 3f, byteArrayOf(1, 2, 3)))

    @Test
    fun boundsGrowWithLinesAndLength() {
        val one = TextBoxes.bounds(box(text = "abcd"))
        assertEquals(100f, one.left, 0f)
        assertEquals(100f + 4 * 20f * TextBoxes.GLYPH_WIDTH, one.right, 0.01f)
        assertEquals(50f + 20f * TextBoxes.LINE_HEIGHT, one.bottom, 0.01f)
        val two = TextBoxes.bounds(box(text = "ab\nabcdef"))
        assertEquals(100f + 6 * 20f * TextBoxes.GLYPH_WIDTH, two.right, 0.01f)
        assertEquals(50f + 2 * 20f * TextBoxes.LINE_HEIGHT, two.bottom, 0.01f)
    }

    @Test
    fun hitTestFindsTheTopmostBoxAndMissesOutside() {
        val a = box(1, "Hello")
        val b = box(2, "Hello")
        assertEquals(2, TextBoxes.hit(listOf(a, b), 105f, 55f)?.id)
        assertNull(TextBoxes.hit(listOf(a), 5f, 5f))
    }

    @Test
    fun tinyBoxStillHasATouchTarget() {
        assertNotNull(TextBoxes.hit(listOf(box(text = "i", size = 4f)), 120f, 75f))
    }

    @Test
    fun moveShiftsThePositionOnly() {
        val moved = TextBoxes.move(box(), 5f, -10f)
        assertEquals(105f, moved.x, 0f)
        assertEquals(40f, moved.y, 0f)
        assertEquals("Hello", moved.text)
    }

    @Test
    fun exportBoundsIncludeTextAndWorkWithoutStrokes() {
        val strokes = WorldBounds(0f, 0f, 50f, 50f)
        val merged = TextBoxes.exportBounds(strokes, listOf(box(x = 200f, y = 10f)))!!
        assertEquals(0f, merged.left, 0f)
        assertTrue(merged.right > 200f)
        val only = TextBoxes.exportBounds(null, listOf(box()))!!
        assertEquals(100f, only.left, 0f)
        assertNull(TextBoxes.exportBounds(null, emptyList()))
    }

    @Test
    fun textOnlyDrawingExportsAtLeastTheMinimumSizeWithTextInside() {
        val b = TextBoxes.exportBounds(null, listOf(box(text = "Hi")))!!
        val l = ExportLayout.of(b.left, b.top, b.right, b.bottom)
        assertTrue(l.widthPx >= ExportLayout.MIN_SIDE_PX && l.heightPx >= ExportLayout.MIN_SIDE_PX)
        val tb = TextBoxes.bounds(box(text = "Hi"))
        assertTrue(tb.left * l.pxPerDp + l.translateXPx >= 0f)
        assertTrue(tb.right * l.pxPerDp + l.translateXPx <= l.widthPx)
        assertTrue(tb.bottom * l.pxPerDp + l.translateYPx <= l.heightPx)
    }

    @Test
    fun undoAndRedoCoverAddEditMoveAndDelete() {
        var h = DrawingHistory<String>().addText(box())
        h = h.updateText(box(text = "Changed"))
        h = h.moveText(1, 10f, 0f).moveText(1, 5f, 0f, extendLast = true)
        assertEquals(115f, h.texts.single().x, 0f)
        h = h.removeText(1)
        assertTrue(h.texts.isEmpty())
        h = h.undo()
        assertEquals(115f, h.texts.single().x, 0f)
        h = h.undo() // the whole drag is one step
        assertEquals(100f, h.texts.single().x, 0f)
        h = h.undo()
        assertEquals("Hello", h.texts.single().text)
        h = h.undo()
        assertTrue(h.texts.isEmpty())
        assertEquals("Hello", h.redo().texts.single().text)
    }

    @Test
    fun textIsSavedAndUndoWorksWithStrokesInTheSameHistory() {
        val s = DrawingState<String>().finished(listOf("a")).textAdded(box())
        assertTrue(s.canSave)
        val undone = s.undone()
        assertEquals(listOf("a"), undone.history.items)
        assertTrue(undone.history.texts.isEmpty())
        assertTrue(DrawingState<String>().textAdded(box()).canSave)
    }

    @Test
    fun clearRemovesTextAndCanBeUndone() {
        val s = DrawingState<String>().textAdded(box()).cleared()
        assertFalse(s.canSave)
        assertEquals(1, s.undone().history.texts.size)
    }

    @Test
    fun textCountIsCapped() {
        var h = DrawingHistory<String>()
        repeat(TextBoxes.MAX_TEXTS + 5) { h = h.addText(box(id = it + 1)) }
        assertEquals(TextBoxes.MAX_TEXTS, h.texts.size)
    }

    @Test
    fun textRoundTripsThroughTheFile() {
        val texts = listOf(box(1, "Héllo\nwörld 日本"), box(2, "x", 3.5f, -4f, 32f))
        val back = StrokeRecordCodec.drawingFromBytes(StrokeRecordCodec.toBytes(records(), texts))
        assertEquals(records(), back.strokes)
        assertEquals(texts, back.texts)
    }

    @Test
    fun oldFileWithoutTextSectionLoadsWithNoText() {
        val old = StrokeRecordCodec.toBytes(records())
        val back = StrokeRecordCodec.drawingFromBytes(old)
        assertEquals(records(), back.strokes)
        assertTrue(back.texts.isEmpty())
        // A file without text is byte-identical to the old format, and a file with text starts with those bytes.
        assertTrue(StrokeRecordCodec.toBytes(records(), emptyList()).contentEquals(old))
        val withText = StrokeRecordCodec.toBytes(records(), listOf(box()))
        assertTrue(withText.copyOf(old.size).contentEquals(old))
    }

    @Test
    fun wideCharactersGetWiderEstimates() {
        val latin = TextBoxes.widthOf(box(text = "abcd"))
        val cjk = TextBoxes.widthOf(box(text = "\u3042\u3044\u3046\u3048"))
        assertTrue(cjk > latin)
        assertEquals(4 * 20f, cjk, 0.01f)
    }

    @Test
    fun exportBoundsUseTheGivenWidth() {
        val b = TextBoxes.exportBounds(null, listOf(box(text = "abcd"))) { 500f }!!
        assertEquals(600f, b.right, 0.01f)
    }

    @Test
    fun truncatedTextSectionIsRejected() {
        val bytes = StrokeRecordCodec.toBytes(records(), listOf(box()))
        for (cut in listOf(1, 3, 10)) {
            try {
                StrokeRecordCodec.drawingFromBytes(bytes.copyOf(bytes.size - cut))
                fail("expected IOException for cut $cut")
            } catch (_: IOException) {
            }
        }
    }

    @Test
    fun oversizedOrInvalidTextFieldsAreRejected() {
        val base = StrokeRecordCodec.toBytes(records())
        fun withSection(count: Int, size: Float, length: Int, payload: Int = 0): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(base)
            DataOutputStream(out).apply {
                writeInt(0x54585431)
                writeInt(1)
                writeInt(count)
                if (count > 0) {
                    writeFloat(1f); writeFloat(1f); writeFloat(size); writeInt(0); writeInt(length)
                    write(ByteArray(payload))
                }
            }
            return out.toByteArray()
        }
        listOf(
            withSection(TextBoxes.MAX_TEXTS + 1, 20f, 0),
            withSection(-1, 20f, 0),
            withSection(1, 20f, Int.MAX_VALUE),
            withSection(1, 20f, -1),
            withSection(1, 20f, 100, payload = 3), // length larger than the data
            withSection(1, Float.NaN, 0),
            withSection(1, 5000f, 0),
        ).forEachIndexed { i, bytes ->
            try {
                StrokeRecordCodec.drawingFromBytes(bytes)
                fail("expected IOException for case $i")
            } catch (_: IOException) {
            }
        }
    }

    @Test
    fun unknownTrailingDataIsRejectedAndLongTextIsTrimmed() {
        try {
            StrokeRecordCodec.drawingFromBytes(StrokeRecordCodec.toBytes(records()) + byteArrayOf(1, 2, 3, 4, 5))
            fail("expected IOException")
        } catch (_: IOException) {
        }
        val long = box(text = "a".repeat(TextBoxes.MAX_TEXT_CHARS + 50))
        val back = StrokeRecordCodec.drawingFromBytes(StrokeRecordCodec.toBytes(records(), listOf(long)))
        assertEquals(TextBoxes.MAX_TEXT_CHARS, back.texts.single().text.length)
    }
}
