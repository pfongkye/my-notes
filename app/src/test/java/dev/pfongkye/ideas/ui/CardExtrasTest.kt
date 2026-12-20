package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.data.ExtractionEntity
import dev.pfongkye.ideas.data.ExtractionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardExtrasTest {
    private fun row(kind: ExtractionKind, text: String, media: String = "m1") =
        ExtractionEntity("$kind-$media", "c", media, kind, text, "p", "m", null, 1)

    @Test
    fun aFailedCaptureWithSavedReadingsShowsThem() {
        val extras = extrasOf(listOf(row(ExtractionKind.OCR, "hello"), row(ExtractionKind.DIAGRAM, "")))
        assertEquals(listOf("hello"), extras.ocr)
        assertTrue(extras.diagramFailed)
    }

    @Test
    fun theReadingSetAsideByRelireShowsOnlyWhileThereIsNoNewOne() {
        val failed = extrasOf(listOf(row(ExtractionKind.OCR_PREVIOUS, "old"), row(ExtractionKind.DIAGRAM_PREVIOUS, "flowchart TD\nA-->B")))
        assertEquals(listOf("old"), failed.ocr)
        assertEquals(listOf("flowchart TD\nA-->B"), failed.diagrams)

        val redone = extrasOf(
            listOf(row(ExtractionKind.OCR_PREVIOUS, "old"), row(ExtractionKind.OCR, "new"), row(ExtractionKind.OCR_PREVIOUS, "other", "m2")),
        )
        assertEquals(listOf("new", "other"), redone.ocr)
        assertFalse(redone.diagramFailed)
    }
}
