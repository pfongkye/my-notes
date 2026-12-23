package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.CategoryTotal
import dev.pfongkye.ideas.data.DayTotal
import dev.pfongkye.ideas.data.ExpenseEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class ChartDataTest {
    private val march = MonthRange(YearMonth.of(2025, 3))
    private fun day(d: Int, m: Int = 3) = LocalDate.of(2025, m, d).toEpochDay()

    private fun expense(title: String, amount: Long) =
        ExpenseEntity(amountMinor = amount, currency = "EUR", categoryId = null, title = title, dateDay = day(1), createdAt = 0)

    @Test
    fun sharesAreSortedAndSumToOne() {
        val s = ChartData.categoryShares(listOf(CategoryTotal(1, 300), CategoryTotal(null, 100), CategoryTotal(2, 600), CategoryTotal(3, 0)))
        assertEquals(listOf<Long?>(2, 1, null), s.map { it.categoryId })
        assertEquals(0.6f, s[0].fraction, 0.001f)
        assertEquals(1f, s.sumOf { it.fraction.toDouble() }.toFloat(), 0.001f)
    }

    @Test
    fun sharesEmptyWhenNothingSpent() {
        assertTrue(ChartData.categoryShares(emptyList()).isEmpty())
        assertTrue(ChartData.categoryShares(listOf(CategoryTotal(1, 0))).isEmpty())
    }

    @Test
    fun cumulativeCoversTheMonthAndAddsUp() {
        val p = ChartData.dailyCumulative(march, listOf(DayTotal(day(2), 500), DayTotal(day(4), 250)), limit = 3100)
        assertEquals(31, p.size)
        assertEquals(0L, p[0].cumulative)
        assertEquals(500L, p[1].cumulative)
        assertEquals(500L, p[2].cumulative)
        assertEquals(750L, p.last().cumulative)
        assertEquals(100L, p[0].pace)
        assertEquals(3100L, p.last().pace)
    }

    @Test
    fun cumulativeStopsAtTodayAndHasNoPaceWithoutLimit() {
        val p = ChartData.dailyCumulative(march, listOf(DayTotal(day(2), 500)), limit = null, uptoDay = day(10))
        assertEquals(10, p.size)
        assertNull(p[0].pace)
        assertEquals(31, ChartData.dailyCumulative(march, emptyList(), null, uptoDay = day(1, 4)).size)
    }

    @Test
    fun lastMonthsFillsGapsOldestFirst() {
        val bars = ChartData.lastMonths(march, listOf(DayTotal(day(5, 3), 100), DayTotal(day(9, 3), 50), DayTotal(day(20, 12) - 365, 70)))
        assertEquals(6, bars.size)
        assertEquals(YearMonth.of(2024, 10), bars.first().month)
        assertEquals(YearMonth.of(2025, 3), bars.last().month)
        assertEquals(150L, bars.last().total)
        assertEquals(0L, bars[3].total)
    }

    @Test
    fun firstDayIsStartOfOldestMonth() {
        assertEquals(LocalDate.of(2024, 10, 1).toEpochDay(), ChartData.firstDay(march))
    }

    @Test
    fun topItemsGroupByTitleIgnoringCase() {
        val top = ChartData.topItems(listOf(expense("Water", 150), expense("water", 150), expense("Lunch", 1000), expense("Bread", 120), expense(" ", 5000)), limit = 2)
        assertEquals(listOf("Lunch", "Water"), top.map { it.title })
        assertEquals(300L, top[1].total)
        assertEquals(2, top[1].count)
    }

    @Test
    fun anArchivedCategoryKeepsItsSlice() {
        // Shares are by category id: removing (archiving) a category does not drop or merge what was spent in it.
        val s = ChartData.categoryShares(listOf(CategoryTotal(1, 300), CategoryTotal(9, 100)))
        assertEquals(listOf<Long?>(1, 9), s.map { it.categoryId })
    }
}
