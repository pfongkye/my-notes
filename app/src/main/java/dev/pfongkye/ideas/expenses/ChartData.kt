package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.CategoryTotal
import dev.pfongkye.ideas.data.DayTotal
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ProductMonthRow
import java.time.YearMonth

/** One slice of the category donut. [fraction] is the share of the total, between 0 and 1. */
data class CategorySlice(val categoryId: Long?, val total: Long, val fraction: Float)

/** Cumulative spend at the end of [day] (1 based day of the month) and the budget pace line at the same day. */
data class DayPoint(val day: Int, val cumulative: Long, val pace: Long?)

/** Total of one month for the bar chart. */
data class MonthBar(val month: YearMonth, val total: Long)

/** An item and what it cost over the month. */
data class TopItem(val title: String, val total: Long, val count: Int)

/** Quantity and spend of one product in one month, for the trend chart. */
data class ProductPoint(val month: YearMonth, val quantityMilli: Long, val spentMinor: Long)

/** The unit price of one product in one month, minor units per unit. */
data class PricePoint(val month: YearMonth, val priceMinor: Long)

/** Pure builders for the overview charts. No Android. Amounts are minor units. */
object ChartData {
    /** Slices by decreasing total. Zero or negative totals are dropped. Empty when nothing was spent. */
    fun categoryShares(totals: List<CategoryTotal>): List<CategorySlice> {
        val positive = totals.filter { it.total > 0 }
        val sum = positive.sumOf { it.total }
        if (sum <= 0) return emptyList()
        return positive.sortedByDescending { it.total }.map { CategorySlice(it.categoryId, it.total, it.total.toFloat() / sum) }
    }

    /**
     * One point per day of [month] from day 1 to the last day, or to [uptoDay] (epoch day) when it falls in the
     * month, so the line stops today. The budget pace is the limit spread evenly over the days, null with no limit.
     */
    fun dailyCumulative(month: MonthRange, byDay: List<DayTotal>, limit: Long?, uptoDay: Long? = null): List<DayPoint> {
        val perDay = byDay.associate { it.day to it.total }
        val last = if (uptoDay != null && uptoDay in month) (uptoDay - month.startDay + 1).toInt() else month.daysInMonth
        var running = 0L
        return (1..last).map { d ->
            running += perDay[month.startDay + d - 1] ?: 0
            DayPoint(d, running, limit?.takeIf { it > 0 }?.let { it * d / month.daysInMonth })
        }
    }

    /** The [count] months ending at [month], oldest first, with the total of each (0 when nothing was spent). */
    fun lastMonths(month: MonthRange, byDay: List<DayTotal>, count: Int = 6): List<MonthBar> {
        val months = (count - 1 downTo 0).map { month.yearMonth.minusMonths(it.toLong()) }
        val totals = HashMap<YearMonth, Long>()
        byDay.forEach { totals.merge(YearMonth.from(java.time.LocalDate.ofEpochDay(it.day)), it.total, Long::plus) }
        return months.map { MonthBar(it, totals[it] ?: 0) }
    }

    /** The first epoch day to load so that [lastMonths] has data for every bar. */
    fun firstDay(month: MonthRange, count: Int = 6): Long = month.yearMonth.minusMonths((count - 1).toLong()).atDay(1).toEpochDay()

    /** The [limit] biggest items of the month grouped by title (case insensitive), by total. */
    fun topItems(expenses: List<ExpenseEntity>, limit: Int = 5): List<TopItem> =
        expenses.filter { it.title.isNotBlank() }
            .groupBy { it.title.trim().lowercase() }
            .map { (_, list) -> TopItem(list.first().title.trim(), list.sumOf { it.amountMinor }, list.size) }
            .sortedWith(compareByDescending<TopItem> { it.total }.thenBy { it.title })
            .take(limit)

    /** The [count] months ending at [month], oldest first, with the quantity and spend of a product in [unit] (zero when not bought). */
    fun productTrend(rows: List<ProductMonthRow>, productId: Long, unit: String, month: MonthRange, count: Int = 6): List<ProductPoint> {
        val mine = rows.filter { it.productId == productId && it.unit == unit }.groupBy { it.month }
        return (count - 1 downTo 0).map { back ->
            val m = month.yearMonth.minusMonths(back.toLong())
            val list = mine[m.toString()].orEmpty()
            ProductPoint(m, list.sumOf { it.quantityMilli }, list.sumOf { it.spentMinor })
        }
    }

    /** The unit price per month, oldest first, only for the last [count] months up to [month] that had a purchase with a quantity. */
    fun priceHistory(rows: List<ProductMonthRow>, productId: Long, unit: String, month: MonthRange, count: Int = 12): List<PricePoint> =
        rows.filter { it.productId == productId && it.unit == unit && it.quantityMilli > 0 && YearMonth.parse(it.month) <= month.yearMonth }
            .groupBy { it.month }
            .toSortedMap()
            .mapNotNull { (m, list) ->
                InventoryState.unitPrice(list.sumOf { it.spentMinor }, list.sumOf { it.quantityMilli })?.let { PricePoint(YearMonth.parse(m), it) }
            }
            .takeLast(count)

    /** The unit a product is mostly bought in: the one with the highest spend over [rows], "" for pieces when it ties. */
    fun mainUnit(rows: List<ProductMonthRow>, productId: Long): String =
        rows.filter { it.productId == productId }.groupBy { it.unit }.maxByOrNull { (_, l) -> l.sumOf { it.spentMinor } }?.key ?: ""
}
