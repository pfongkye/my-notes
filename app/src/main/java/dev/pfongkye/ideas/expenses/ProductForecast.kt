package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ProductMonthRow
import java.time.YearMonth

/** The unit price of a product in two months. [percent] is the change from [previousMinor] to [currentMinor], rounded. */
data class PriceChange(val previousMonth: String, val currentMonth: String, val previousMinor: Long, val currentMinor: Long, val percent: Int)

/**
 * What a product is expected to cost and how much of it to buy next month. [unit] is "" for pieces. [monthsConsidered] is
 * how many months of the window the forecast rests on, and [lowHistory] is true under [InventoryStats.MIN_MONTHS].
 * [likelyToBuy] is true when it was bought in at least half of those months.
 */
data class ProductForecast(
    val productId: Long,
    val unit: String,
    val categoryId: Long?,
    val expectedQuantityMilli: Long,
    val expectedSpendMinor: Long,
    val monthsConsidered: Int,
    val monthsBought: Int,
    val lowHistory: Boolean,
    val likelyToBuy: Boolean,
)

/** Expected spend of one category ([categoryId] null: none) on products, set against its budget if it has one. */
data class CategoryForecast(val categoryId: Long?, val expectedSpendMinor: Long, val lowHistory: Boolean, val budget: BudgetStatus?)

data class InventoryForecast(
    val month: MonthRange,
    val products: List<ProductForecast>,
    val categories: List<CategoryForecast>,
    /** The overall budget against the expected spend on products. Receipts with lines are only part of what is spent. */
    val overall: BudgetStatus?,
) {
    val likelyToBuy: List<ProductForecast> get() = products.filter { it.likelyToBuy }
}

/** Statistics of the product inventory. Pure and deterministic, nothing is read from the clock. */
object InventoryStats {
    /** Months looked back for the forecast. */
    const val WINDOW = 6

    /** Fewer months of history than this flags a forecast as weak. */
    const val MIN_MONTHS = 3

    /**
     * The unit price of [productId] in [unit] in the latest month with a purchase against the month with a purchase before
     * it, or null when there are not two such months. The price of a month is what was spent divided by the quantity.
     */
    fun priceChange(rows: List<ProductMonthRow>, productId: Long, unit: String = ""): PriceChange? {
        val prices = rows.filter { it.productId == productId && it.unit == unit && it.quantityMilli > 0 }
            .groupBy { it.month }
            .toSortedMap()
            .map { (month, list) -> month to Math.round(list.sumOf { it.spentMinor } * 1000.0 / list.sumOf { it.quantityMilli }) }
        if (prices.size < 2) return null
        val (pm, pp) = prices[prices.size - 2]
        val (cm, cp) = prices.last()
        val percent = if (pp == 0L) 0 else Math.round((cp - pp) * 100.0 / pp).toInt()
        return PriceChange(pm, cm, pp, cp, percent)
    }

    /** What was spent on [productId] each month, with the months in between that had no purchase counted as zero. */
    fun monthlySpend(rows: List<ProductMonthRow>, productId: Long): List<Pair<String, Long>> {
        val byMonth = rows.filter { it.productId == productId }.groupBy { it.month }.mapValues { (_, l) -> l.sumOf { it.spentMinor } }
        if (byMonth.isEmpty()) return emptyList()
        val first = YearMonth.parse(byMonth.keys.min())
        val last = YearMonth.parse(byMonth.keys.max())
        return generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }.map { it.toString() to (byMonth[it.toString()] ?: 0L) }.toList()
    }

    /**
     * Forecast for [target] from the [rows] before it. For each product and unit, the quantity and the spend are the
     * weighted average of the up to [WINDOW] months before [target], the latest month weighing most (6, 5, 4, 3, 2, 1). The
     * window starts at the first purchase, so a month without purchase counts as zero only after the product was first
     * bought. A product first bought in or after [target] is left out. Only months up to [lastComplete] count, the weights
     * counting back from the month after it, so a month still running is not taken for a short complete one. [budgets] are the ones that apply to [target].
     */
    fun forecast(
        rows: List<ProductMonthRow>,
        target: MonthRange,
        budgets: List<BudgetEntity> = emptyList(),
        lastComplete: YearMonth = target.yearMonth.minusMonths(1),
    ): InventoryForecast {
        // Months after [lastComplete] (a month still running) are left out, so a part month does not weigh as a whole one.
        val end = minOf(lastComplete, target.yearMonth.minusMonths(1)).plusMonths(1)
        val products = rows.filter { YearMonth.parse(it.month) < end }
            .groupBy { it.productId to it.unit }
            .mapNotNull { (key, list) -> forecastOf(key.first, key.second, list, end) }
            .sortedWith(compareByDescending<ProductForecast> { it.expectedSpendMinor }.thenBy { it.productId }.thenBy { it.unit })
        val categories = products.groupBy { it.categoryId }.map { (categoryId, list) ->
            val spend = list.sumOf { it.expectedSpendMinor }
            val months = rows.filter { r -> list.any { it.productId == r.productId } && YearMonth.parse(r.month) < end }.map { it.month }.distinct()
            val budget = effectiveBudgets(budgets, target.key).firstOrNull { it.categoryId != null && it.categoryId == categoryId }
            CategoryForecast(categoryId, spend, months.size < MIN_MONTHS, budget?.let { BudgetStatus(it.limitMinor, spend, it.warnPercent) })
        }.sortedWith(compareByDescending<CategoryForecast> { it.expectedSpendMinor }.thenBy { it.categoryId ?: Long.MAX_VALUE })
        val overall = effectiveBudgets(budgets, target.key).firstOrNull { it.categoryId == null }
            ?.let { BudgetStatus(it.limitMinor, products.sumOf { p -> p.expectedSpendMinor }, it.warnPercent) }
        return InventoryForecast(target, products, categories, overall)
    }

    private fun forecastOf(productId: Long, unit: String, rows: List<ProductMonthRow>, target: YearMonth): ProductForecast? {
        val byMonth = rows.groupBy { YearMonth.parse(it.month) }
        val first = byMonth.keys.min()
        val start = maxOf(first, target.minusMonths(WINDOW.toLong()))
        var weightSum = 0L
        var quantity = 0L
        var spend = 0L
        var considered = 0
        var bought = 0
        var month = start
        while (month < target) {
            val weight = (WINDOW - (target.year * 12 + target.monthValue - (month.year * 12 + month.monthValue)) + 1).toLong()
            val list = byMonth[month].orEmpty()
            weightSum += weight
            quantity += weight * list.sumOf { it.quantityMilli }
            spend += weight * list.sumOf { it.spentMinor }
            considered++
            if (list.isNotEmpty()) bought++
            month = month.plusMonths(1)
        }
        if (considered == 0) return null
        val latest = rows.maxWith(compareBy<ProductMonthRow> { it.month }.thenBy { it.categoryId ?: -1L })
        return ProductForecast(
            productId = productId,
            unit = unit,
            categoryId = latest.categoryId,
            expectedQuantityMilli = divideRounded(quantity, weightSum),
            expectedSpendMinor = divideRounded(spend, weightSum),
            monthsConsidered = considered,
            monthsBought = bought,
            lowHistory = considered < MIN_MONTHS,
            likelyToBuy = considered >= 2 && bought * 2 >= considered,
        )
    }

    private fun divideRounded(sum: Long, by: Long): Long = if (by == 0L) 0 else Math.floorDiv(sum * 2 + by, by * 2)
}
