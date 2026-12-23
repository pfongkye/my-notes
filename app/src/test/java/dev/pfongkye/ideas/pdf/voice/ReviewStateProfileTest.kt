package dev.pfongkye.ideas.pdf.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private val spoken = ReviewItem(t1, "Alicia", null, "alicia", flagged = false, accepted = true)

    private fun conflict() = ReviewState.merge(listOf(saved), listOf(spoken))

    @Test
    fun mergeMakesAConflictRowWithTheSavedValueChosenAndTicked() {
        val other = ReviewItem(textTarget("p1t3", "Nom"), "Lambert", null, "lambert", flagged = false, accepted = true)
        val merged = ReviewState.merge(listOf(saved, weak), listOf(spoken, other))
        assertEquals(listOf("p1t1", "p1t2", "p1t3"), merged.items.map { it.id })
        val row = merged.items[0]
        assertEquals("Alice", row.value)
        assertTrue(row.accepted)
        assertFalse(row.chosenSpoken)
        assertEquals("Alicia", row.other!!.value)
        assertEquals("alicia", row.other!!.quote)
        assertNull(merged.items[1].other)
        assertEquals("Lambert", merged.items[2].value)
        assertNull(merged.items[2].other)
        assertEquals(listOf("Alice", "Lambert"), merged.accepted.map { it.value })
    }

    @Test
    fun theSameValueSaidIsOneRowNotingBothSources() {
        val said = spoken.copy(value = "ALICE", quote = "alice")
        val row = ReviewState.merge(listOf(saved), listOf(said)).items.single()
        assertNull(row.other)
        assertEquals("Alice", row.value)
        assertEquals("alice", row.quote)
        assertNotNull(row.source)
    }

    @Test
    fun switchingToTheSpokenValueAndBackKeepsExactlyOneValue() {
        val review = conflict()
        val said = review.reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN))
        assertEquals(listOf("Alicia"), said.accepted.map { it.value })
        assertTrue(said.items.single().chosenSpoken)
        assertEquals("Alice", said.items.single().other!!.value)
        val back = said.reduce(ReviewAction.Choose("p1t1", ReviewPick.SAVED))
        assertEquals(listOf("Alice"), back.accepted.map { it.value })
        assertEquals(1, back.acceptedCount)
        assertEquals("Alicia", back.items.single().other!!.value)
    }

    @Test
    fun ignoringLeavesTheFieldEmptyAndAChoiceTicksItAgain() {
        val ignored = conflict().reduce(ReviewAction.Choose("p1t1", ReviewPick.IGNORE))
        assertEquals(0, ignored.acceptedCount)
        assertTrue(ignored.accepted.isEmpty())
        assertEquals(listOf("Alicia"), ignored.reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).accepted.map { it.value })
        assertEquals(listOf("Alice"), ignored.reduce(ReviewAction.Choose("p1t1", ReviewPick.SAVED)).accepted.map { it.value })
    }

    @Test
    fun acceptAllAppliesTheSavedValueOfAConflictAndCountsOnePerField() {
        val review = ReviewState.merge(listOf(saved, weak), listOf(spoken))
        val all = review.reduce(ReviewAction.AcceptAll)
        assertEquals(listOf("Alice"), all.accepted.map { it.value })
        assertEquals(1, all.acceptedCount)
        // After a deliberate choice of the spoken value, AcceptAll keeps it.
        val said = review.reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).reduce(ReviewAction.AcceptAll)
        assertEquals(listOf("Alicia"), said.accepted.map { it.value })
    }

    @Test
    fun aWeakSavedMatchWithASpokenValueStaysUntickedUntilTheUserAccepts() {
        val weakSaved = saved.copy(value = "Test", flagged = true, accepted = false)
        val review = ReviewState.merge(listOf(weakSaved), listOf(spoken))
        val row = review.items.single()
        assertEquals("Test", row.value)
        assertFalse(row.chosenSpoken)
        assertFalse(row.accepted)
        assertEquals(0, review.reduce(ReviewAction.AcceptAll).acceptedCount)
        assertEquals(listOf("Test"), review.reduce(ReviewAction.Choose("p1t1", ReviewPick.SAVED)).accepted.map { it.value })
        assertEquals(listOf("Alicia"), review.reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).accepted.map { it.value })
    }

    @Test
    fun aSpokenValueMarkedToCheckIsNeverTheDefault() {
        val doubtful = spoken.copy(flagged = true, accepted = false)
        val row = ReviewState.merge(listOf(saved), listOf(doubtful)).items.single()
        assertEquals("Alice", row.value)
        assertTrue(row.accepted)
        assertTrue(row.other!!.flagged)
        // Choosing it is a deliberate tap and ticks it.
        assertEquals(listOf("Alicia"), ReviewState(listOf(row)).reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).accepted.map { it.value })
    }

    @Test
    fun editingChangesTheChosenValueOnly() {
        val onSaved = conflict().reduce(ReviewAction.Edit("p1t1", "Alix")).items.single()
        assertEquals("Alix", onSaved.value)
        assertFalse(onSaved.chosenSpoken)
        assertEquals("Alicia", onSaved.other!!.value)
        assertNull(onSaved.source)
        val onSpoken = conflict().reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).reduce(ReviewAction.Edit("p1t1", "Alicia B")).items.single()
        assertEquals("Alicia B", onSpoken.value)
        assertTrue(onSpoken.chosenSpoken)
        assertEquals("Alice", onSpoken.other!!.value)
        assertEquals(listOf("Alicia B"), ReviewState(listOf(onSpoken)).accepted.map { it.value })
    }

    @Test
    fun chooseOnARowWithoutAConflictChangesNothing() {
        assertEquals(listOf(saved), ReviewState(listOf(saved)).reduce(ReviewAction.Choose("p1t1", ReviewPick.SPOKEN)).items)
    }
}
