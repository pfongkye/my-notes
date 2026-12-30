package dev.pfongkye.ideas.expenses

import java.math.BigDecimal

/**
 * How much of a product was bought. [milli] is thousandths of the unit: 2000 is two pieces, 80 with unit "kg" is 0.080 kg.
 * [unit] is null for a count of pieces.
 */
data class ReceiptQuantity(val milli: Long, val unit: String? = null) {
    val isCount: Boolean get() = unit == null

    /** The number of pieces, or 1 for a weighed product. */
    val count: Int get() = if (isCount) (milli / 1000).toInt() else 1

    companion object {
        fun count(n: Int) = ReceiptQuantity(n * 1000L)
        fun weight(milli: Long, unit: String) = ReceiptQuantity(milli, unit)
    }
}

/** A reduction on one product line: [amountMinor] is positive, [percent] is the printed "-60%" when there is one. */
data class ReceiptDiscount(val amountMinor: Long, val percent: Int? = null)

/**
 * One product of a receipt. [unitPriceMinor] is the price of one piece (or of one kg, litre...), [totalMinor] is what the
 * line cost before its [discounts]. Integer minor units only.
 */
data class ReceiptLine(
    val name: String,
    val quantity: ReceiptQuantity,
    val unitPriceMinor: Long,
    val totalMinor: Long,
    val discounts: List<ReceiptDiscount> = emptyList(),
    /** A product the user confirmed for this line in the sheet. Not stored: saving links the line and remembers its name as an alias. */
    val confirmedProductId: Long? = null,
) {
    val netMinor: Long get() = totalMinor - discounts.sumOf { it.amountMinor }
}

/**
 * Reads the product lines of a receipt text, offline. Repeated identical lines become one line with a quantity, a weighed
 * product printed over two lines becomes one line with a weight, and a "2EME A -60% NAME -1,55" line is attached to the
 * product it names. Stickers, the VAT recap and the loyalty block are not products. Pure JVM.
 */
object ReceiptLineItems {
    private val endOfItems = Regex("^(montant du|montant a payer|net a payer|total a payer|total ttc|recapitulatif)\\b")
    private val itemLine = Regex("^(.*\\p{L}.*?)\\s+(?:€\\s*)?(\\d+[.,]\\d{2})(?:\\s*(?:EUR|€))?(?:\\s+(?:[A-Z]|\\d+(?:[.,]\\d+)?\\s*%))?$", RegexOption.IGNORE_CASE)
    private val weighedLine = Regex(
        "^(\\d+(?:[.,]\\d+)?)\\s*(kg|g|l)\\s*[xX]\\s*(\\d+[.,]\\d+)\\s*(?:EURO|EUR|€)\\s*/\\s*(?:kg|g|l)\\s+(\\d+[.,]\\d+)\\s*(?:EUR|€)(?:\\s+[A-Z])?$",
        RegexOption.IGNORE_CASE,
    )
    private val discountLine = Regex("^\\d+\\s*(?:eme|ème|e|er)?\\s+a\\s+-\\s*(\\d+)(?:[.,]\\d+)?\\s*%\\s+(.+?)\\s+-\\s*(\\d+[.,]\\d{2})$", RegexOption.IGNORE_CASE)
    private val vatRow = Regex("^[A-Z]\\s+\\d+[.,]\\d+\\s*%\\s+\\d+[.,]\\d{2}\\s+\\d+[.,]\\d{2}\\s+(\\d+[.,]\\d{2})$")
    private val articleCount = Regex("articles?\\s+vendus?\\s*=?\\s*(\\d+)", RegexOption.IGNORE_CASE)

    fun parse(text: String, digits: Int = 2): List<ReceiptLine> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val raw = mutableListOf<ReceiptLine>()
        val discounts = mutableListOf<Triple<String, Long, Int?>>()
        var pendingName: String? = null
        for (line in lines) {
            if (endOfItems.containsMatchIn(ExpenseTextParser.normalize(line))) break
            val name = pendingName
            pendingName = null
            weighedLine.find(line)?.let { m ->
                if (name == null) return@let
                val milli = BigDecimal(m.groupValues[1].replace(',', '.')).movePointRight(3).toLong()
                val unitPrice = Money.parse(m.groupValues[3], digits) ?: return@let
                val total = Money.parse(m.groupValues[4], digits) ?: return@let
                raw += ReceiptLine(name, ReceiptQuantity.weight(milli, m.groupValues[2].lowercase()), unitPrice, total)
                return@let
            }?.let { continue }
            discountLine.find(line)?.let { m ->
                val amount = Money.parse(m.groupValues[3], digits)
                if (amount != null) discounts += Triple(m.groupValues[2], amount, m.groupValues[1].toIntOrNull())
                continue
            }
            val item = itemLine.find(line)
            if (item != null) {
                val price = Money.parse(item.groupValues[2], digits) ?: continue
                raw += ReceiptLine(item.groupValues[1].trim(), ReceiptQuantity.count(1), price, price)
            } else if (line.any(Char::isLetter)) {
                // A name alone may be the first of the two lines of a weighed product.
                pendingName = line
            }
        }
        var merged = merge(raw)
        for ((target, amount, percent) in discounts) {
            val key = ExpenseTextParser.normalize(target)
            val index = merged.indexOfLast { ExpenseTextParser.normalize(it.name).let { n -> n.startsWith(key) || key.startsWith(n) } }
            if (index >= 0) merged = merged.toMutableList().also { it[index] = it[index].copy(discounts = it[index].discounts + ReceiptDiscount(amount, percent)) }
        }
        return merged
    }

    /** Identical counted lines (same name and unit price) become one line with a quantity. Weighed lines stay apart. */
    private fun merge(lines: List<ReceiptLine>): List<ReceiptLine> {
        val result = mutableListOf<ReceiptLine>()
        for (line in lines) {
            val i = if (line.quantity.isCount) result.indexOfFirst { it.quantity.isCount && it.name == line.name && it.unitPriceMinor == line.unitPriceMinor } else -1
            if (i < 0) result += line
            else result[i] = result[i].copy(quantity = ReceiptQuantity.count(result[i].quantity.count + line.quantity.count), totalMinor = result[i].totalMinor + line.totalMinor)
        }
        return result
    }

    /** The TTC amounts of the VAT recap rows added up (the last column of "A 5,50% 89,71 4,93 94,64"), or null without a recap. */
    fun vatRecapTtcMinor(text: String, digits: Int = 2): Long? {
        val rows = text.lines().mapNotNull { vatRow.find(it.trim())?.groupValues?.get(1)?.let { v -> Money.parse(v, digits) } }
        return rows.takeIf { it.isNotEmpty() }?.sum()
    }

    /** The "Nombre d'articles vendus= 32" figure, or null when the receipt does not print one. */
    fun declaredArticleCount(text: String): Int? =
        articleCount.find(ExpenseTextParser.normalize(text))?.groupValues?.get(1)?.toIntOrNull()
}
