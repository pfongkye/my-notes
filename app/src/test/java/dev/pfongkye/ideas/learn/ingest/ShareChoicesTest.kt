package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.capture.ShareChoice
import dev.pfongkye.ideas.capture.ShareChoices
import dev.pfongkye.ideas.data.ImportCandidate
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareChoicesTest {
    private fun c(mime: String?) = ImportCandidate("uri", mime, 10L)

    private val pdf = listOf(c("application/pdf"))

    @Test
    fun learnIsTheThirdChoiceNextToNotesAndForms() {
        assertEquals(listOf(ShareChoice.NOTES, ShareChoice.FORMS, ShareChoice.LEARN), ShareChoices.offered(true, true, pdf, false))
    }

    @Test
    fun learnIsOfferedOnlyWhileTheModuleIsOn() {
        assertEquals(listOf(ShareChoice.NOTES, ShareChoice.FORMS), ShareChoices.offered(true, false, pdf, false))
        assertEquals(listOf(ShareChoice.NOTES), ShareChoices.offered(false, false, pdf, false))
    }

    @Test
    fun learnTakesImagesTextFilesAndSharedText() {
        assertEquals(listOf(ShareChoice.NOTES, ShareChoice.LEARN), ShareChoices.offered(true, true, listOf(c("image/png"), c("image/png")), false))
        assertEquals(listOf(ShareChoice.NOTES, ShareChoice.LEARN), ShareChoices.offered(false, true, emptyList(), hasText = true))
        assertEquals(listOf(ShareChoice.NOTES), ShareChoices.offered(false, true, emptyList(), hasText = false))
    }
}
