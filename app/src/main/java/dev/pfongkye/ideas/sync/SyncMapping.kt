package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.data.ExpenseDao
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.expenses.ProductSeed
import dev.pfongkye.ideas.expenses.ReceiptDiscount
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptQuantity

/** Turns what [SyncLog] reads into wire records. The receipt file and everything not listed in [WireExpense] stay home. */
class SyncWireMapper(private val expenses: ExpenseDao) {
    /** The record to send, or null for a live record whose expense row is missing (nothing to say about it). */
    suspend fun toWire(change: SyncChange): WireExpense? {
        val record = change.record
        if (record.deleted) return WireExpense(record.syncId, record.hlc, deleted = true, mergedInto = record.mergedInto)
        val e = change.expense ?: return null
        val lines = change.lines.sortedBy { it.position }.map { l ->
            val product = l.productId?.let { expenses.product(it) }
            WireLine(
                position = l.position, name = l.name, quantityMilli = l.quantityMilli, unit = l.unit, unitPriceMinor = l.unitPriceMinor,
                totalMinor = l.totalMinor, discountMinor = l.discountMinor, discountPercent = l.discountPercent,
                productName = product?.displayName?.takeIf { it != l.name },
                productBarcode = product?.barcode,
            )
        }
        return WireExpense(
            syncId = record.syncId, hlc = record.hlc, amountMinor = e.amountMinor, currency = e.currency, dateDay = e.dateDay,
            title = e.title, note = e.note, source = e.source.name, quantity = e.quantity, barcode = e.barcode, createdAt = e.createdAt,
            category = change.category?.let { WireCategory(it.key, it.name, it.iconKey, it.color) },
            lines = lines,
        )
    }
}

/** The local row of a received expense. [receiptPath] is the one this phone already has, if any: receipts are never synced. */
internal fun WireExpense.toEntity(categoryId: Long?, receiptPath: String?): ExpenseEntity = ExpenseEntity(
    amountMinor = amountMinor, currency = currency, categoryId = categoryId, title = title, note = note, dateDay = dateDay,
    source = runCatching { ExpenseSource.valueOf(source) }.getOrDefault(ExpenseSource.TEXT),
    receiptPath = receiptPath, barcode = barcode, quantity = quantity.coerceAtLeast(1), createdAt = createdAt,
)

/** The product lines in receipt order, as the repository saves them. */
internal fun WireExpense.toLines(): List<ReceiptLine> = lines.sortedBy { it.position }.map { l ->
    ReceiptLine(
        l.name, ReceiptQuantity(l.quantityMilli, l.unit), l.unitPriceMinor, l.totalMinor,
        if (l.discountMinor > 0 || l.discountPercent != null) listOf(ReceiptDiscount(l.discountMinor, l.discountPercent)) else emptyList(),
    )
}

/** What the sender knew about the product of each line, in the same order as [toLines]. */
internal fun WireExpense.toSeeds(): List<ProductSeed?> =
    lines.sortedBy { it.position }.map { l -> if (l.productName != null || l.productBarcode != null) ProductSeed(l.productName, l.productBarcode) else null }
