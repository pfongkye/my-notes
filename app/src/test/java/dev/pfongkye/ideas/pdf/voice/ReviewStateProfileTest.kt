package dev.pfongkye.ideas.pdf.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewStateProfileTest {
    private val t1 = textTarget("p1t1", "Prénom")
    private val t2 = textTarget("p1t2", "École")
    private val saved = ReviewItem(t1, "Alice", null, "", flagged = false, accepted = true, source = ProfileSource("Alice", "Prénom"))
    private val weak = ReviewItem(t2, "Test", null, "", flagged = true, accepted = false, source = ProfileSource("Paul", "École"))

    @Test
    fun weakSavedValuesStartUntickedAndAcceptAllLeavesThem() {
        val review = ReviewState(listOf(saved, weak))
        assertEquals(1, review.acceptedCount)
        assertFalse(review.reduce(ReviewAction.AcceptAll).items[1].accepted)
        assertTrue(review.reduce(ReviewAction.Toggle("p1t2")).items[1].accepted)
    }

    @Test
    fun editingDropsTheSourceBecauseTheValueIsNoLongerTheSavedOne() {
        val edited = ReviewState(listOf(saved)).reduce(ReviewAction.Edit("p1t1", "Alicia")).items.single()
        assertEquals("Alicia", edited.value)
        assertNull(edited.source)
    }

    @Test
    fun mergeTakesTheSpokenValueAndOffersTheSavedOne() {
        val spoken = ReviewItem(t1, "Alicia", null, "alicia", flagged = false, accepted = true)
        val other = ReviewItem(textTarget("p1t3", "Nom"), "Lambert", null, "lambert", flagged = false, accepted = true)
        val merged = ReviewState.merge(listOf(saved, weak), listOf(spoken, other))
        assertEquals(listOf("p1t1", "p1t2", "p1t3"), merged.items.map { it.id })
        assertEquals("Alicia", merged.items[0].value)
        assertEquals("Alice", merged.items[0].other!!.value)
        assertNull(merged.items[1].other)
        assertEquals("Lambert", merged.items[2].value)
        assertEquals(listOf("Alicia", "Lambert"), merged.accepted.map { it.value })
    }

    @Test
    fun useOtherSwapsBackAndForth() {
        val spoken = ReviewItem(t1, "Alicia", null, "alicia", flagged = false, accepted = true)
        val merged = ReviewState.merge(listOf(saved), listOf(spoken))
        val once = merged.reduce(ReviewAction.UseOther("p1t1"))
        assertEquals("Alice", once.items.single().value)
        assertEquals("Alicia", once.items.single().other!!.value)
        assertEquals("Alicia", once.reduce(ReviewAction.UseOther("p1t1")).items.single().value)
        // Nothing to swap with: unchanged.
        assertEquals(listOf(saved), ReviewState(listOf(saved)).reduce(ReviewAction.UseOther("p1t1")).items)
    }

    @Test
    fun aSpokenValueWinsOverASavedOneAndAFlaggedSpokenOneDoesNot() {
        val spoken = ReviewItem(t1, "Alicia", null, "alicia", flagged = false, accepted = true)
        val won = ReviewState.merge(listOf(saved), listOf(spoken)).items.single()
        assertEquals("Alicia", won.value)
        assertEquals("Alice", won.other!!.value)
        val doubtful = spoken.copy(flagged = true, accepted = false)
        val kept = ReviewState.merge(listOf(saved), listOf(doubtful)).items.single()
        assertEquals("Alice", kept.value)
        assertEquals("Alicia", kept.other!!.value)
    }
}
