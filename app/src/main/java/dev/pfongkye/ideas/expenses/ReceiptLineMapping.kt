package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.data.PendingReceiptLineEntity
import dev.pfongkye.ideas.data.ReceiptLineEntity

/*
 * Stored lines carry one discount: the sum of the discounts of the line, with the printed percent of the first one that
 * has a percent. Receipts print at most one reduction per product, so nothing is lost in practice.
 */

private fun List<ReceiptDiscount>.amount(): Long = sumOf { it.amountMinor }

private fun List<ReceiptDiscount>.percent(): Int? = firstNotNullOfOrNull { it.percent }

private fun discountsOf(amountMinor: Long, percent: Int?): List<ReceiptDiscount> =
    if (amountMinor > 0 || percent != null) listOf(ReceiptDiscount(amountMinor, percent)) else emptyList()

fun List<ReceiptLine>.toEntities(expenseId: Long): List<ReceiptLineEntity> = mapIndexed { i, l ->
    ReceiptLineEntity(
        expenseId = expenseId, position = i, name = l.name, quantityMilli = l.quantity.milli, unit = l.quantity.unit,
        unitPriceMinor = l.unitPriceMinor, totalMinor = l.totalMinor, discountMinor = l.discounts.amount(), discountPercent = l.discounts.percent(),
    )
}

fun List<ReceiptLine>.toPendingEntities(pendingId: String): List<PendingReceiptLineEntity> = mapIndexed { i, l ->
    PendingReceiptLineEntity(
        pendingId = pendingId, position = i, name = l.name, quantityMilli = l.quantity.milli, unit = l.quantity.unit,
        unitPriceMinor = l.unitPriceMinor, totalMinor = l.totalMinor, discountMinor = l.discounts.amount(), discountPercent = l.discounts.percent(),
    )
}

fun ReceiptLineEntity.toLine() = ReceiptLine(
    name, ReceiptQuantity(quantityMilli, unit), unitPriceMinor, totalMinor, discountsOf(discountMinor, discountPercent),
)

fun PendingReceiptLineEntity.toLine() = ReceiptLine(
    name, ReceiptQuantity(quantityMilli, unit), unitPriceMinor, totalMinor, discountsOf(discountMinor, discountPercent),
)
