package dev.pfongkye.ideas.expenses

import java.math.BigDecimal

/**
 * One product line as the user edits it in the expense sheet: everything is the text of a field. [unit] and [percent]
 * are kept as read and shown, not typed. Turn it back with [toLine], which gives null while a field is not a valid number.
 */
data class ReceiptLineForm(
    val name: String = "",
    val quantity: String = "1",
    val unit: String? = null,
    val unitPrice: String = "",
    val total: String = "",
    val discount: String = "",
    val percent: Int? = null,
) {
    /** The line, or null when the name is empty, the quantity is not positive or an amount cannot be read. */
    fun toLine(digits: Int): ReceiptLine? {
        val milli = quantityMilli(quantity) ?: return null
        val unitMinor = Money.parse(unitPrice, digits) ?: return null
        val totalMinor = Money.parse(total, digits) ?: return null
        val discountMinor = if (discount.isBlank()) 0L else Money.parse(discount, digits) ?: return null
        if (name.isBlank() || milli <= 0) return null
        val discounts = if (discountMinor > 0) listOf(ReceiptDiscount(discountMinor, percent)) else emptyList()
        return ReceiptLine(name.trim(), ReceiptQuantity(milli, unit), unitMinor, totalMinor, discounts)
    }

    companion object {
        fun of(line: ReceiptLine, digits: Int) = ReceiptLineForm(
            name = line.name,
            quantity = BigDecimal.valueOf(line.quantity.milli, 3).stripTrailingZeros().toPlainString(),
            unit = line.quantity.unit,
            unitPrice = Money.plain(line.unitPriceMinor, digits),
            total = Money.plain(line.totalMinor, digits),
            discount = line.discounts.sumOf { it.amountMinor }.takeIf { it > 0 }?.let { Money.plain(it, digits) } ?: "",
            percent = line.discounts.firstNotNullOfOrNull { it.percent },
        )

        /** "2", "0.080" or "0,5" in thousandths, or null when it is not a number. */
        fun quantityMilli(text: String): Long? {
            val value = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
            return value.movePointRight(3).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
        }

        /** How many rows of [forms] have content but cannot be read as a line. Empty rows do not count: they are ignored. */
        fun invalidCount(forms: List<ReceiptLineForm>, digits: Int): Int = forms.count {
            val empty = it.name.isBlank() && it.unitPrice.isBlank() && it.total.isBlank() && it.discount.isBlank()
            !empty && it.toLine(digits) == null
        }

        /** The valid lines of [forms]. Lines with an invalid field are left out: check [invalidCount] first. */
        fun linesOf(forms: List<ReceiptLineForm>, digits: Int): List<ReceiptLine> = forms.mapNotNull { it.toLine(digits) }
    }
}
