package dev.pfongkye.ideas.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CaptureTypeTest {
    @Test
    fun audioWithImageOrPdfIsMixed() {
        assertEquals(CaptureType.MIXED, captureTypeOf(listOf(MediaKind.AUDIO, MediaKind.IMAGE)))
        assertEquals(CaptureType.MIXED, captureTypeOf(listOf(MediaKind.AUDIO, MediaKind.PDF, MediaKind.IMAGE)))
    }

    @Test
    fun singleKindsKeepTheirType() {
        assertEquals(CaptureType.VOICE, captureTypeOf(listOf(MediaKind.AUDIO)))
        assertEquals(CaptureType.IMAGE, captureTypeOf(listOf(MediaKind.IMAGE, MediaKind.IMAGE)))
        assertEquals(CaptureType.PDF, captureTypeOf(listOf(MediaKind.PDF)))
        assertEquals(CaptureType.TEXT, captureTypeOf(listOf(MediaKind.TEXT)))
        assertNull(captureTypeOf(emptyList()))
    }

    @Test
    fun mimeTypesMapToKindsAndBack() {
        assertEquals(MediaKind.IMAGE, MediaFiles.kindOf("image/jpeg"))
        assertEquals(MediaKind.PDF, MediaFiles.kindOf("application/pdf"))
        assertEquals(MediaKind.TEXT, MediaFiles.kindOf("text/plain"))
        assertNull(MediaFiles.kindOf("image/gif"))
        assertNull(MediaFiles.kindOf(null))
        assertEquals("image/png", MediaFiles.mimeOfFileName("abc.PNG"))
        assertEquals("application/pdf", MediaFiles.mimeOfFileName("x.pdf"))
    }
}
