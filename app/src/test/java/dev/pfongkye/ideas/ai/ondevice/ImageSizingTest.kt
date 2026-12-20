package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImageSizingTest {
    @Test
    fun smallImagesAreNotEnlarged() {
        assertEquals(800 to 600, ImageSizing.fit(800, 600))
        assertEquals(1024 to 1024, ImageSizing.fit(1024, 1024))
    }

    @Test
    fun largeImagesFitTheLongEdgeAndKeepTheRatio() {
        assertEquals(1024 to 768, ImageSizing.fit(4000, 3000))
        assertEquals(768 to 1024, ImageSizing.fit(3000, 4000))
        assertEquals(1024 to 1, ImageSizing.fit(100_000, 10))
    }

    @Test
    fun pdfPagesAreScaledUpToTheLongEdge() {
        assertEquals(724 to 1024, ImageSizing.fit(595, 842, allowUpscale = true))
    }

    @Test
    fun sampleSizeKeepsBothSidesAtOrAboveTheTarget() {
        assertEquals(1, ImageSizing.sampleSize(1500, 1000))
        assertEquals(2, ImageSizing.sampleSize(2048, 2048))
        assertEquals(2, ImageSizing.sampleSize(4000, 3000))
        assertEquals(4, ImageSizing.sampleSize(4200, 4100))
        // A thin panorama is limited by its short side.
        assertEquals(1, ImageSizing.sampleSize(10_000, 1500))
    }

    @Test
    fun pagePlanCapsPagesAndNotesTheSkippedOnes() {
        val short = PagePlan.of(3)
        assertEquals(3, short.read)
        assertEquals(0, short.skipped)
        assertNull(short.note())
        assertNull(PagePlan.of(ImageSizing.MAX_PDF_PAGES).note())
        val long = PagePlan.of(10)
        assertEquals(ImageSizing.MAX_PDF_PAGES, long.read)
        assertEquals(4, long.skipped)
        assertEquals("[Pages 7 to 10 of 10 were not read: the on-device reader reads the first 6 pages only.]", long.note())
        assertEquals(2, PagePlan.of(10, maxPages = 2).read)
    }
}
