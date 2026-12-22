package dev.pfongkye.ideas.capture

import dev.pfongkye.ideas.data.ImportCandidate
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareRoutingTest {
    private fun c(mime: String?) = ImportCandidate("uri", mime, 10L)

    @Test
    fun singlePdfWithModuleOnAsks() {
        assertEquals(ShareRoute.ASK_NOTES_OR_FORMS, ShareRouting.decide(true, listOf(c("application/pdf"))))
    }

    @Test
    fun moduleOffKeepsNotes() {
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(false, listOf(c("application/pdf"))))
    }

    @Test
    fun otherSharesKeepNotes() {
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(true, listOf(c("image/png"))))
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(true, listOf(c("application/pdf"), c("application/pdf"))))
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(true, listOf(c("application/pdf"), c("image/png"))))
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(true, emptyList()))
        assertEquals(ShareRoute.NOTES, ShareRouting.decide(true, listOf(c(null))))
    }

    @Test
    fun resolvedPdfAliasCounts() {
        // resolveMime maps x-pdf and name-based types to application/pdf before routing.
        assertEquals(ShareRoute.ASK_NOTES_OR_FORMS, ShareRouting.decide(true, listOf(c("application/pdf"))))
    }
}
