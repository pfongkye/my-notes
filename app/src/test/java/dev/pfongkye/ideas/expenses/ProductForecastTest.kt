package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ProductMonthRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

class ProductForecastTest {
    private val target = MonthRange(YearMonth.of(2025, 7))

    private fun row(month: String, spent: Long, qty: Long = 1000, product: Long = 1, unit: String = "", category: Long? = 10, purchases: Int = 1) =
        ProductMonthRow(product, month, unit, category, qty, purchases, spent, 0)

    @Test
    fun noDataGivesAnEmptyForecast() {
        val f = InventoryStats.forecast(emptyList(), target)
        assertTrue(f.products.isEmpty() && f.categories.isEmpty())
        assertNull(f.overall)
        assertTrue(InventoryStats.monthlySpend(emptyList(), 1).isEmpty())
        assertNull(InventoryStats.priceChange(emptyList(), 1))
    }

    @Test
    fun recentMonthsWeighMore() {
        // Months 100..600, latest weighs 6: (100*1+200*2+300*3+400*4+500*5+600*6)/21 = 433.3
        val rows = listOf("2025-01" to 100L, "2025-02" to 200L, "2025-03" to 300L, "2025-04" to 400L, "2025-05" to 500L, "2025-06" to 600L).map { row(it.first, it.second) }
        val p = InventoryStats.forecast(rows, target).products.single()
        assertEquals(433L, p.expectedSpendMinor)
        assertEquals(6, p.monthsConsidered)
        assertFalse(p.lowHistory)
    }

    @Test
    fun emptyMonthsCountAsZeroOnlyAfterTheFirstPurchase() {
        // First bought in April, nothing in May, 300 in June. Window April..June: weights 1,2,3? April d=3 -> 4, May -> 5, June -> 6.
        val rows = listOf(row("2025-04", 300), row("2025-06", 300))
        val p = InventoryStats.forecast(rows, target).products.single()
        assertEquals(3, p.monthsConsidered)
        assertEquals(2, p.monthsBought)
        // (4*300 + 5*0 + 6*300) / 15 = 200
        assertEquals(200L, p.expectedSpendMinor)
        assertFalse(p.lowHistory)
    }

    @Test
    fun lowHistoryAndLikelyToBuy() {
        val p = InventoryStats.forecast(listOf(row("2025-05", 100), row("2025-06", 100)), target).products.single()
        assertTrue(p.lowHistory)
        assertTrue(p.likelyToBuy)
        val rare = InventoryStats.forecast(listOf(row("2025-01", 100), row("2025-06", 100)), target).products.single()
        assertEquals(6, rare.monthsConsidered)
        assertFalse(rare.likelyToBuy)
        val once = InventoryStats.forecast(listOf(row("2025-06", 100)), target).products.single()
        assertTrue(once.lowHistory)
        assertFalse(once.likelyToBuy)
    }

    @Test
    fun aProductFirstBoughtInTheTargetMonthIsLeftOut() {
        assertTrue(InventoryStats.forecast(listOf(row("2025-07", 100), row("2025-08", 100)), target).products.isEmpty())
    }

    @Test
    fun unitsAreNotMixed() {
        val rows = listOf(row("2025-06", 300, qty = 3000), row("2025-06", 400, qty = 800, unit = "kg"))
        val f = InventoryStats.forecast(rows, target)
        assertEquals(setOf("" to 3000L, "kg" to 800L), f.products.map { it.unit to it.expectedQuantityMilli }.toSet())
    }

    @Test
    fun categoriesAreComparedWithBudgets() {
        val rows = listOf(row("2025-06", 300), row("2025-06", 200, product = 2), row("2025-06", 50, product = 3, category = 11))
        val budgets = listOf(
            BudgetEntity(categoryId = 10, month = null, limitMinor = 400, warnPercent = 80),
            BudgetEntity(categoryId = null, month = null, limitMinor = 1000),
        )
        val f = InventoryStats.forecast(rows, target, budgets)
        val food = f.categories.first { it.categoryId == 10L }
        assertEquals(500L, food.expectedSpendMinor)
        assertEquals(BudgetLevel.OVER, food.budget!!.level)
        assertNull(f.categories.first { it.categoryId == 11L }.budget)
        assertEquals(550L, f.overall!!.spent)
    }

    @Test
    fun priceChangeComparesTheLastTwoMonthsWithData() {
        val rows = listOf(row("2025-03", 200, qty = 1000), row("2025-05", 250, qty = 1000), row("2025-06", 0, qty = 0, purchases = 0))
        val c = InventoryStats.priceChange(rows, 1)!!
        assertEquals("2025-03", c.previousMonth)
        assertEquals("2025-05", c.currentMonth)
        assertEquals(25, c.percent)
    }

    @Test
    fun monthlySpendFillsGapsWithZero() {
        val rows = listOf(row("2025-03", 200), row("2025-05", 250))
        assertEquals(listOf("2025-03" to 200L, "2025-04" to 0L, "2025-05" to 250L), InventoryStats.monthlySpend(rows, 1))
        assertNotNull(rows)
    }

    @Test
    fun aRunningMonthIsLeftOutAndWeightsCountBackFromTheLastCompleteOne() {
        // Selected month June is running, target July: only months up to May count, May weighs 6.
        val rows = listOf(row("2025-04", 300), row("2025-05", 600), row("2025-06", 50))
        val p = InventoryStats.forecast(rows, target, lastComplete = YearMonth.of(2025, 5)).products.single()
        // (300*5 + 600*6) / 11
        assertEquals(464L, p.expectedSpendMinor)
        assertEquals(2, p.monthsConsidered)
    }
}
