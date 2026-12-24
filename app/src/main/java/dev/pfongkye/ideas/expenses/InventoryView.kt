package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.data.ProductLastPrice
import dev.pfongkye.ideas.data.ProductMonthRow
import dev.pfongkye.ideas.data.ProductRank
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

/**
 * One product in one unit over the selected month. [unit] is "" for pieces. Prices are minor units per unit after
 * discounts, null when no quantity was recorded. [lastPriceMinor] is the unit price printed on the latest purchase ever
 * seen, [change] compares the two latest months with a purchase.
 */
data class ProductLine(
    val productId: Long,
    val name: String,
    val unit: String,
    val categoryId: Long?,
    val quantityMilli: Long,
    val purchases: Int,
    val spentMinor: Long,
    val discountMinor: Long,
    val averagePriceMinor: Long?,
    val lastPriceMinor: Long?,
    val change: PriceChange?,
)

/** A labelled value of a bar chart. [value] is minor units for spend and milli units for quantity. */
data class ProductBar(val productId: Long, val label: String, val unit: String, val value: Long)

/** Everything the inventory screen shows for the selected month. Pure data, built by [InventoryState.build]. */
data class InventoryState(
    val month: MonthRange = MonthRange.of(LocalDate.now()),
    val currency: String = "EUR",
    val categories: List<ExpenseCategoryEntity> = emptyList(),
    val products: List<ProductEntity> = emptyList(),
    /** The selected month, one line per product and unit, the biggest spend first. */
    val lines: List<ProductLine> = emptyList(),
    /** Up to 12 months ending at the selected one, for the charts of a product and the forecast. */
    val rows: List<ProductMonthRow> = emptyList(),
    val topSpend: List<ProductBar> = emptyList(),
    /** Most bought products of the month by unit, pieces ("") first. */
    val topQuantity: Map<String, List<ProductBar>> = emptyMap(),
    /** What is expected for the month after [month]. */
    val forecast: InventoryForecast = InventoryForecast(month.next(), emptyList(), emptyList(), null),
) {
    val isEmpty: Boolean get() = lines.isEmpty()
    val spentMinor: Long get() = lines.sumOf { it.spentMinor }
    val discountMinor: Long get() = lines.sumOf { it.discountMinor }

    fun nameOf(productId: Long): String = products.firstOrNull { it.id == productId }?.displayName.orEmpty()

    companion object {
        /** Months of history loaded for the charts and the forecast. */
        const val HISTORY_MONTHS = 12

        /** The first epoch day to load for [month]. */
        fun firstDay(month: MonthRange): Long = month.yearMonth.minusMonths((HISTORY_MONTHS - 1).toLong()).atDay(1).toEpochDay()

        fun build(
            month: MonthRange,
            currency: String,
            categories: List<ExpenseCategoryEntity>,
            products: List<ProductEntity>,
            rows: List<ProductMonthRow>,
            lastPrices: List<ProductLastPrice>,
            topSpend: List<ProductRank>,
            topQuantity: Map<String, List<ProductRank>>,
            budgets: List<BudgetEntity>,
            today: LocalDate = LocalDate.now(),
        ): InventoryState {
            val byId = products.associateBy { it.id }
            val last = lastPrices.associate { (it.productId to it.unit) to it.unitPriceMinor }
            val lines = rows.filter { it.month == month.key && byId.containsKey(it.productId) }
                .groupBy { it.productId to it.unit }
                .map { (key, list) ->
                    val quantity = list.sumOf { it.quantityMilli }
                    val spent = list.sumOf { it.spentMinor }
                    ProductLine(
                        productId = key.first,
                        name = byId.getValue(key.first).displayName,
                        unit = key.second,
                        categoryId = list.maxBy { it.spentMinor }.categoryId,
                        quantityMilli = quantity,
                        purchases = list.sumOf { it.purchases },
                        spentMinor = spent,
                        discountMinor = list.sumOf { it.discountMinor },
                        averagePriceMinor = unitPrice(spent, quantity),
                        lastPriceMinor = last[key],
                        change = InventoryStats.priceChange(rows, key.first, key.second),
                    )
                }
                .sortedWith(compareByDescending<ProductLine> { it.spentMinor }.thenBy { it.name.lowercase() }.thenBy { it.unit })
            fun bars(ranks: List<ProductRank>, value: (ProductRank) -> Long) =
                ranks.mapNotNull { r -> byId[r.productId]?.let { ProductBar(r.productId, it.displayName, r.unit, value(r)) } }.filter { it.value > 0 }
            return InventoryState(
                month = month,
                currency = currency,
                categories = categories,
                products = products,
                lines = lines,
                rows = rows,
                topSpend = bars(topSpend) { it.spentMinor },
                topQuantity = topQuantity.mapValues { (_, ranks) -> bars(ranks) { it.quantityMilli } }.filterValues { it.isNotEmpty() },
                forecast = InventoryStats.forecast(rows, month.next(), budgets, minOf(month.yearMonth, YearMonth.from(today).minusMonths(1))),
            )
        }

        /** Minor units per unit of quantity, null when there is no quantity. */
        fun unitPrice(spentMinor: Long, quantityMilli: Long): Long? =
            if (quantityMilli <= 0) null else Math.round(spentMinor * 1000.0 / quantityMilli)
    }
}

/** Formats milli units as a plain number: 3000 is "3", 1250 is "1.25". The unit is added by the caller. */
fun formatQuantity(quantityMilli: Long, locale: Locale): String {
    val whole = quantityMilli / 1000
    val fraction = Math.abs(quantityMilli % 1000)
    if (fraction == 0L) return String.format(locale, "%d", whole)
    val digits = String.format(locale, "%03d", fraction).trimEnd('0')
    val separator = java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator
    return String.format(locale, "%d", whole) + separator + digits
}
