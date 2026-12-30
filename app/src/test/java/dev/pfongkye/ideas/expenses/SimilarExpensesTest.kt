package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.SimilarExpenses.Analysis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SimilarExpensesTest {
    private fun e(id: Long, title: String, category: Long?, day: Long = 100) =
        ExpenseEntity(id, 1000, "EUR", category, title, dateDay = day, createdAt = id)

    private val other = 9L

    @Test
    fun keyDropsPaymentWordsDatesAndCardNumbers() {
        assertEquals("carrefour market", SimilarExpenses.merchantKey("CB CARREFOUR MARKET 12/03 CARTE 4974XXXXXXXX1234"))
        assertEquals(SimilarExpenses.merchantKey("Carrefour Market"), SimilarExpenses.merchantKey("PRLV CARREFOUR MARKET"))
    }

    @Test
    fun sameKeyIsSimilar_andItselfIsNotListed() {
        val a = e(1, "Boulangerie Paul", 2)
        val all = listOf(a, e(2, "CB BOULANGERIE PAUL 03/04", null), e(3, "Pharmacie", null))
        assertEquals(listOf(2L), SimilarExpenses.findSimilar(a, all).map { it.id })
    }

    @Test
    fun similarityIsConservative() {
        assertTrue(SimilarExpenses.similarKeys("carrefour market", "carrefour market lyon"))
        assertFalse(SimilarExpenses.similarKeys("carrefour market", "carrefour city"))
        assertFalse(SimilarExpenses.similarKeys("carrefour", "carrefour market"))
        assertFalse(SimilarExpenses.similarKeys("", ""))
    }

    @Test
    fun emptyKeyMatchesNothing() {
        assertTrue(SimilarExpenses.findSimilar(e(1, "CB 12/03", 2), listOf(e(2, "CB 13/03", null))).isEmpty())
    }

    @Test
    fun noSimilar_whenListIsEmptyOrAllAlreadyHaveTheCategory() {
        assertEquals(Analysis.NoSimilar, SimilarExpenses.analyse(2, other, emptyList()))
        assertEquals(Analysis.NoSimilar, SimilarExpenses.analyse(2, other, listOf(e(2, "x", 2))))
    }

    @Test
    fun uncategorisedMeansNullOrTheDefaultCategory() {
        val similar = listOf(e(2, "x", null), e(3, "x", other), e(4, "x", 2))
        val analysis = SimilarExpenses.analyse(2, other, similar) as Analysis.Offer
        assertEquals(listOf(2L, 3L), analysis.uncategorised.map { it.id })
    }

    @Test
    fun otherCategoriesMakeAConflictWithCounts() {
        val similar = listOf(e(2, "x", 5), e(3, "x", 5), e(4, "x", 2), e(5, "x", null))
        val analysis = SimilarExpenses.analyse(2, other, similar) as Analysis.Conflict
        assertEquals(mapOf(5L to 2, 2L to 1), analysis.counts)
        assertEquals(listOf(5L), analysis.uncategorised.map { it.id })
    }

    @Test
    fun agreedCategoryNeedsOneRealCategory() {
        assertEquals(5L, SimilarExpenses.agreedCategory(other, listOf(e(1, "x", 5), e(2, "x", 5), e(3, "x", null), e(4, "x", other))))
        assertNull(SimilarExpenses.agreedCategory(other, listOf(e(1, "x", 5), e(2, "x", 6))))
        assertNull(SimilarExpenses.agreedCategory(other, listOf(e(1, "x", other), e(2, "x", null))))
    }
}
