package dev.pfongkye.ideas.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportPlanTest {
    private fun c(name: String, mime: String?, size: Long? = 1000) = ImportCandidate(name, mime, size)

    @Test
    fun keepsImagesPdfsAndTextFiles() {
        val plan = planImport(listOf(c("a", "image/jpeg"), c("b", "application/pdf"), c("c", "text/plain"), c("d", "image/heic")))
        assertEquals(listOf("a", "b", "c", "d"), plan.items)
        assertEquals(0, plan.skipped)
    }

    @Test
    fun dropsUnsupportedTypesAndOversizedFiles() {
        val plan = planImport(
            listOf(
                c("ok", "image/png"),
                c("video", "video/mp4"),
                c("audio", "audio/mp4"),
                c("unknown", null),
                c("big", "image/png", MediaFiles.MAX_IMPORT_BYTES + 1),
                c("edge", "image/png", MediaFiles.MAX_IMPORT_BYTES),
                c("nosize", "application/pdf", null),
            ),
        )
        assertEquals(listOf("ok", "edge", "nosize"), plan.items)
        assertEquals(4, plan.skipped)
    }

    @Test
    fun limitsTheNumberOfItems() {
        val plan = planImport((1..MAX_IMPORT_ITEMS + 3).map { c("i$it", "image/jpeg") })
        assertEquals(MAX_IMPORT_ITEMS, plan.items.size)
        assertEquals(3, plan.skipped)
    }

    @Test
    fun sharedTextIsKeptOnlyWithoutItems() {
        val textOnly = planImport<String>(emptyList(), "  an idea  ")
        assertEquals("an idea", textOnly.text)
        assertTrue(textOnly.items.isEmpty())

        val withImage = planImport(listOf(c("a", "image/jpeg")), "https://example.com/pic")
        assertNull(withImage.text)
        assertEquals(listOf("a"), withImage.items)

        assertTrue(planImport<String>(emptyList(), "   ").isEmpty)
        assertTrue(planImport(listOf(c("v", "video/mp4")), "text").isEmpty)
    }

    @Test
    fun importedKindsGiveTheCaptureType() {
        val plan = planImport(listOf(c("a", "image/jpeg"), c("b", "application/pdf")))
        val kinds = plan.items.map { MediaFiles.kindOf(if (it == "a") "image/jpeg" else "application/pdf")!! }
        assertEquals(CaptureType.MIXED, captureTypeOf(kinds))
    }
}
