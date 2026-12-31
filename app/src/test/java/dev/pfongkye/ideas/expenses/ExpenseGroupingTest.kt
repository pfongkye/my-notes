package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExpenseGroupingTest {
    private fun category(id: Long, name: String) = ExpenseCategoryEntity(id, name, "other", 0, id.toInt(), false)
    private fun expense(id: Long, amount: Long, category: Long?, day: Long, createdAt: Long = id) =
        ExpenseEntity(id, amount, "EUR", category, "e$id", dateDay = day, createdAt = createdAt)

    private val categories = listOf(category(1, "Food"), category(2, "bills"), category(3, "Cars"))
    private fun group(list: List<ExpenseEntity>, grouping: ExpenseGrouping) = groupExpenses(list, grouping, categories) { it.name }

    @Test
    fun byDateMakesOneGroupPerDayNewestFirstWithTheTotal() {
        val list = listOf(expense(3, 300, 1, 20), expense(2, 200, 2, 20), expense(1, 100, 1, 18))
        val groups = group(list, ExpenseGrouping.DATE)
        assertEquals(listOf("day-20", "day-18"), groups.map { it.key })
        assertEquals(listOf(500L, 100L), groups.map { it.total })
        assertEquals(listOf(20L, 18L), groups.map { it.day })
        assertEquals(listOf(3L, 2L), groups[0].expenses.map { it.id })
    }

    @Test
    fun byDateSortsDaysEvenWhenTheInputIsNot() {
        val groups = group(listOf(expense(1, 1, 1, 5), expense(2, 1, 1, 9), expense(3, 1, 1, 7)), ExpenseGrouping.DATE)
        assertEquals(listOf(9L, 7L, 5L), groups.map { it.day })
    }

    @Test
    fun byCategorySortsTheBiggestTotalFirst() {
        val list = listOf(expense(1, 100, 1, 1), expense(2, 900, 3, 1), expense(3, 500, 2, 1), expense(4, 300, 1, 1))
        val groups = group(list, ExpenseGrouping.CATEGORY)
        assertEquals(listOf("cat-3", "cat-2", "cat-1"), groups.map { it.key })
        assertEquals(listOf(900L, 500L, 400L), groups.map { it.total })
        assertEquals(listOf(3L, 2L, 1L), groups.map { it.categoryId })
    }

    @Test
    fun byCategoryBreaksATieByNameIgnoringCase() {
        val groups = group(listOf(expense(1, 100, 1, 1), expense(2, 100, 2, 1), expense(3, 100, 3, 1)), ExpenseGrouping.CATEGORY)
        assertEquals(listOf("bills", "Cars", "Food"), groups.map { g -> categories.first { it.id == g.categoryId }.name })
    }

    @Test
    fun noCategoryComesLastEvenWhenItIsTheBiggest() {
        val groups = group(listOf(expense(1, 100, 1, 1), expense(2, 9_000, null, 1)), ExpenseGrouping.CATEGORY)
        assertEquals(listOf("cat-1", "cat-none"), groups.map { it.key })
        assertEquals(null, groups.last().categoryId)
    }

    @Test
    fun anUnknownCategoryIdCountsAsNoCategory() {
        val groups = group(listOf(expense(1, 100, 99, 1), expense(2, 50, null, 1), expense(3, 10, 1, 1)), ExpenseGrouping.CATEGORY)
        assertEquals(listOf("cat-1", "cat-none"), groups.map { it.key })
        assertEquals(listOf(2L, 1L), groups.last().expenses.map { it.id })
        assertEquals(150L, groups.last().total)
    }

    @Test
    fun insideACategoryTheNewestExpenseComesFirst() {
        val list = listOf(expense(1, 1, 1, 10), expense(2, 1, 1, 12, createdAt = 5), expense(3, 1, 1, 12, createdAt = 9), expense(4, 1, 1, 12, createdAt = 9))
        assertEquals(listOf(4L, 3L, 2L, 1L), group(list, ExpenseGrouping.CATEGORY).single().expenses.map { it.id })
    }

    @Test
    fun noExpensesMakeNoGroups() {
        assertTrue(group(emptyList(), ExpenseGrouping.DATE).isEmpty())
        assertTrue(group(emptyList(), ExpenseGrouping.CATEGORY).isEmpty())
    }

    @Test
    fun theGroupingFallsBackToDateForAnUnknownName() {
        assertEquals(ExpenseGrouping.CATEGORY, ExpenseGrouping.fromName("CATEGORY"))
        assertEquals(ExpenseGrouping.DATE, ExpenseGrouping.fromName("DATE"))
        assertEquals(ExpenseGrouping.DATE, ExpenseGrouping.fromName("WEEK"))
        assertEquals(ExpenseGrouping.DATE, ExpenseGrouping.fromName(null))
    }
}
