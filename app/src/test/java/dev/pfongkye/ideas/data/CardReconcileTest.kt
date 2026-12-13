package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.IdeaDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardReconcileTest {
    private fun card(edited: String) = CardEntity(
        "c", "My title", "My summary", "My body", CardStatus.KEPT, 1, 2, edited, "p1",
    )

    private val draft = IdeaDraft("New title", "New summary", "New body", listOf("t"), listOf("q?"), "p2")

    @Test
    fun uneditedCardIsFullyRegenerated() {
        val r = reconcileDraft(card(""), draft)
        assertEquals(CardRefresh("New title", "New summary", "New body", replaceTags = true, replaceQuestions = true), r)
    }

    @Test
    fun editedFieldsAreNeverOverwritten() {
        val r = reconcileDraft(card("title,body,tags"), draft)
        assertEquals("My title", r.title)
        assertEquals("New summary", r.summary)
        assertEquals("My body", r.bodyMd)
        assertFalse(r.replaceTags)
        assertTrue(r.replaceQuestions)
    }

    @Test
    fun everyFieldEditedMeansNothingChanges() {
        val r = reconcileDraft(card("title,summary,body,tags,questions"), draft)
        assertEquals(CardRefresh("My title", "My summary", "My body", replaceTags = false, replaceQuestions = false), r)
    }
}
