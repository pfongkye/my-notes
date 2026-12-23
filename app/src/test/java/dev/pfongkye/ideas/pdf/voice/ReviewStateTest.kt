package dev.pfongkye.ideas.pdf.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewStateTest {
    private val name = textTarget("p1t1", "Nom")
    private val city = textTarget("p2t1", "Ville", page = 1)
    private val sex = groupTarget("p1t2", "Sexe", listOf("Garçon", "Fille"))

    private fun fill(t: FillTarget, value: String, status: FillValidator.Status = FillValidator.Status.OK, option: Int? = null) =
        FillValidator.Fill(t, value, "quote $value", status, option)

    private val review = ReviewState.of(
        listOf(
            fill(name, "Martin"),
            fill(sex, "Fille", option = 1),
            fill(city, "Lyon", FillValidator.Status.NEEDS_CHECK),
        ),
    )

    @Test
    fun flaggedValuesStartOffAndTheOthersOn() {
        assertEquals(listOf(true, true, false), review.items.map { it.accepted })
        assertEquals(listOf(false, false, true), review.items.map { it.flagged })
        assertEquals(listOf("p1t1", "p1t2"), review.accepted.map { it.id })
        assertEquals(2, review.acceptedCount)
    }

    @Test
    fun itemsAreGroupedByPageInOrder() {
        assertEquals(listOf(0, 1), review.byPage.map { it.first })
        assertEquals(listOf("p1t1", "p1t2"), review.byPage[0].second.map { it.id })
    }

    @Test
    fun toggleSkipsAnAcceptedValueAndAcceptsASkippedOne() {
        val skipped = review.reduce(ReviewAction.Toggle("p1t1"))
        assertFalse(skipped.items[0].accepted)
        val accepted = skipped.reduce(ReviewAction.Toggle("p2t1"))
        assertTrue(accepted.items[2].accepted)
        assertTrue("the flag stays until the user edits", accepted.items[2].flagged)
        assertEquals(listOf("p1t2", "p2t1"), accepted.accepted.map { it.id })
    }

    @Test
    fun anEditAcceptsAndClearsTheFlag() {
        val edited = review.reduce(ReviewAction.Edit("p2t1", "  Lille "))
        val item = edited.items[2]
        assertEquals("Lille", item.value)
        assertTrue(item.accepted)
        assertFalse(item.flagged)
    }

    @Test
    fun aBlankEditChangesNothing() {
        assertEquals(review, review.reduce(ReviewAction.Edit("p1t1", "   ")))
    }

    @Test
    fun editingAChoiceTakesAnOptionOfTheTarget() {
        val edited = review.reduce(ReviewAction.Edit("p1t2", "x", option = 0))
        assertEquals("Garçon", edited.items[1].value)
        assertEquals(0, edited.items[1].option)
        assertEquals(review, review.reduce(ReviewAction.Edit("p1t2", "x", option = 5)))
        assertEquals(review, review.reduce(ReviewAction.Edit("p1t2", "x", option = null)))
    }

    @Test
    fun acceptAllLeavesFlaggedValuesOff() {
        val all = review.reduce(ReviewAction.AcceptAll)
        assertEquals(listOf(true, true, false), all.items.map { it.accepted })
    }

    @Test
    fun acceptAllKeepsAFlaggedValueTheUserAccepted() {
        val all = review.reduce(ReviewAction.Toggle("p2t1")).reduce(ReviewAction.AcceptAll)
        assertEquals(3, all.acceptedCount)
    }

    @Test
    fun anUnknownIdChangesNothing() {
        assertEquals(review, review.reduce(ReviewAction.Toggle("nope")))
        assertEquals(review, review.reduce(ReviewAction.Edit("nope", "x")))
    }
}
