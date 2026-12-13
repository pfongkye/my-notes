package dev.pfongkye.ideas.draw

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class StrokeRecordsTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val records = listOf(
        StrokeRecord(PenTool.PEN, 0xFF000000.toInt(), 3f, byteArrayOf(1, 2, 3)),
        StrokeRecord(PenTool.HIGHLIGHTER, 0x66FFEB3B, 16f, ByteArray(300) { it.toByte() }),
        StrokeRecord(PenTool.PEN, 0xFFD32F2F.toInt(), 8f, ByteArray(0)),
    )

    @Test
    fun roundTripKeepsEveryField() {
        assertEquals(records, StrokeRecordCodec.fromBytes(StrokeRecordCodec.toBytes(records)))
    }

    @Test
    fun emptyDrawingRoundTrips() {
        assertTrue(StrokeRecordCodec.fromBytes(StrokeRecordCodec.toBytes(emptyList())).isEmpty())
    }

    private fun assertRejected(bytes: ByteArray) {
        try {
            StrokeRecordCodec.fromBytes(bytes)
            fail("expected IOException")
        } catch (e: IOException) {
            // expected
        }
    }

    @Test
    fun foreignTruncatedAndFutureFilesAreRejected() {
        assertRejected(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12))
        val good = StrokeRecordCodec.toBytes(records)
        assertRejected(good.copyOf(good.size - 5))
        assertRejected(ByteArray(0))
        assertRejected(good.copyOf().also { it[7] = 9 })
    }

    @Test
    fun sidecarSitsNextToThePng() {
        val dir = tmp.newFolder("media")
        val png = File(dir, "abc.png")
        assertEquals(File(dir, "abc.ink"), DrawingFiles.sidecarOf(png))
        assertNull(DrawingFiles.strokesOf(png))
        DrawingFiles.sidecarOf(png).writeBytes(StrokeRecordCodec.toBytes(records))
        assertEquals(DrawingFiles.sidecarOf(png), DrawingFiles.strokesOf(png))
    }

    @Test
    fun hugeLengthFieldInATinyFileIsRejectedWithoutAllocatingIt() {
        val bytes = StrokeRecordCodec.toBytes(listOf(StrokeRecord(PenTool.PEN, 0, 1f, byteArrayOf(1, 2))))
        // The last four bytes before the 2 input bytes are the length. Claim 30 MB.
        val at = bytes.size - 2 - 4
        val claimed = 30 * 1024 * 1024
        for (k in 0..3) bytes[at + k] = (claimed shr (24 - 8 * k)).toByte()
        assertRejected(bytes)
    }
}
