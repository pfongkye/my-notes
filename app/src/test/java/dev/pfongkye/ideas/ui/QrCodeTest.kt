package dev.pfongkye.ideas.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.pfongkye.ideas.sync.HouseholdStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeTest {
    private fun decode(text: String): String {
        val (pixels, width) = QrCodes.pixels(text)
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, pixels.size / width, pixels)))
        return QRCodeReader().decode(bitmap).text
    }

    @Test
    fun theHouseholdCodeReadsBackExactly() {
        val text = HouseholdStore.qrOf(ByteArray(32) { (it * 5 + 1).toByte() })
        assertEquals(text, decode(text))
    }

    @Test
    fun theImageIsSquareAndBlackOnWhite() {
        val (pixels, width) = QrCodes.pixels("ideas-household://join?v=1&k=AAAA")
        assertEquals(0, pixels.size % width)
        assertEquals(width, pixels.size / width)
        assertTrue(width >= 512)
        assertEquals(setOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), pixels.toSet())
        // The quiet zone: the first pixel is white.
        assertEquals(0xFFFFFFFF.toInt(), pixels[0])
    }
}
