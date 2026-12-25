package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.data.ProductLastPrice
import dev.pfongkye.ideas.data.ProductMonthRow
import dev.pfongkye.ideas.data.ProductRank
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth
import java.util.Locale

class InventoryViewTest {
    private val march = MonthRange(YearMonth.of(2025, 3))
    private val kiwi = ProductEntity(1, "Kiwi", "kiwi", null, null, 0)
    private val lime = ProductEntity(2, "Lime", "lime", null, null, 0)

    private fun row(product: Long, month: String, qty: Long, spent: Long, unit: String = "", discount: Long = 0, purchases: Int = 1) =
        ProductMonthRow(product, month, unit, 5, qty, purchases, spent, discount)

    private fun build(rows: List<ProductMonthRow>, budgets: List<BudgetEntity> = emptyList(), last: List<ProductLastPrice> = emptyList()) =
        InventoryState.build(march, "EUR", emptyList(), listOf(kiwi, lime), rows, last, emptyList(), emptyMap(), budgets)

    @Test
    fun emptyMonthHasNoLinesAndNoForecast() {
        val s = build(emptyList())
        assertTrue(s.isEmpty)
        assertEquals(0L, s.spentMinor)
        assertEquals(0L, s.discountMinor)
        assertTrue(s.topSpend.isEmpty() && s.topQuantity.isEmpty())
        assertTrue(s.forecast.products.isEmpty() && s.forecast.categories.isEmpty())
        assertNull(s.forecast.overall)
    }

    @Test
    fun otherMonthsDoNotMakeTheSelectedMonthNonEmpty() {
        val s = build(listOf(row(1, "2025-01", 1000, 200)))
        assertTrue(s.isEmpty)
        assertEquals(1, s.forecast.products.size)
    }

    @Test
    fun linesAreOnePerProductAndUnitBiggestSpendFirst() {
        val s = build(
            listOf(
                row(1, "2025-03", 3000, 600, discount = 50, purchases = 2),
                row(2, "2025-03", 500, 900, unit = "kg"),
                row(2, "2025-03", 2000, 100),
            ),
            last = listOf(ProductLastPrice(1, "", 210, 0)),
        )
        assertEquals(listOf(2L to "kg", 1L to "", 2L to ""), s.lines.map { it.productId to it.unit })
        val k = s.lines[1]
        assertEquals(200L, k.averagePriceMinor)
        assertEquals(210L, k.lastPriceMinor)
        assertEquals(50L, k.discountMinor)
        assertEquals(2, k.purchases)
        assertEquals(1600L, s.spentMinor)
        assertNull(k.change)
    }

    @Test
    fun priceChangeComparesTheTwoLatestMonthsWithAPurchase() {
        val s = build(listOf(row(1, "2025-01", 1000, 200), row(1, "2025-03", 1000, 250)))
        assertEquals(25, s.lines.single().change?.percent)
    }

    @Test
    fun forecastTargetsTheMonthAfterTheSelectedOne() {
        val s = build(listOf(row(1, "2025-03", 1000, 200)))
        assertEquals(YearMonth.of(2025, 4), s.forecast.month.yearMonth)
        assertNotNull(s.forecast.products.singleOrNull())
        assertTrue(s.forecast.products.single().lowHistory)
    }

    @Test
    fun barsDropUnknownProductsAndZeroValues() {
        val s = InventoryState.build(
            march, "EUR", emptyList(), listOf(kiwi), emptyList(), emptyList(),
            topSpend = listOf(ProductRank(1, "", 1000, 300, 1), ProductRank(99, "", 1000, 900, 1), ProductRank(1, "kg", 0, 0, 1)),
            topQuantity = mapOf("" to listOf(ProductRank(1, "", 4000, 300, 1)), "kg" to listOf(ProductRank(99, "kg", 1, 1, 1))),
            budgets = emptyList(),
        )
        assertEquals(listOf(300L), s.topSpend.map { it.value })
        assertEquals(setOf(""), s.topQuantity.keys)
    }

    @Test
    fun quantityIsFormattedWithoutTrailingZeros() {
        assertEquals("3", formatQuantity(3000, Locale.US))
        assertEquals("1.25", formatQuantity(1250, Locale.US))
        assertEquals("0,08", formatQuantity(80, Locale.FRANCE))
        assertEquals("0", formatQuantity(0, Locale.US))
    }
}
