package dev.pfongkye.ideas.expenses

import kotlin.math.abs

/** Something that does not add up on a receipt. */
sealed interface ReceiptFinding {
    /** Lines minus discounts differ from the paid total by more than the tolerance. [differenceMinor] is lines minus paid. */
    data class SumMismatch(val differenceMinor: Long, val toleranceMinor: Long) : ReceiptFinding

    /** Quantity times unit price is not the line total, within rounding. */
    data class QuantityTimesUnitMismatch(val name: String, val expectedMinor: Long, val actualMinor: Long) : ReceiptFinding

    /** A printed percentage and its amount disagree by more than one minor unit. */
    data class DiscountMismatch(val name: String, val percent: Int, val expectedMinor: Long, val actualMinor: Long) : ReceiptFinding

    /** The VAT recap amounts added up differ from the paid total. */
    data class VatMismatch(val vatTotalMinor: Long, val paidMinor: Long) : ReceiptFinding

    /** The pieces counted differ from "Nombre d'articles vendus". */
    data class ArticleCountMismatch(val counted: Int, val declared: Int) : ReceiptFinding
}

/** [differenceMinor] is the signed difference: lines minus discounts minus the paid total. Positive means the lines add up to too much. */
data class ReceiptCheckResult(val findings: List<ReceiptFinding>, val differenceMinor: Long) {
    val ok: Boolean get() = findings.isEmpty()
}

/**
 * The deterministic check that runs on what the AI or the offline parser read. Integer arithmetic only. Pure JVM.
 *
 * Rounding: a shop rounds each discount and each weighed line on its own, so the sum is allowed to be off by 1 minor unit
 * per discount and per weighed line ([toleranceFor]). A percentage discount is expected to be the unit price (or the line
 * total) times the percent, rounded half up, and may differ by 1 minor unit: 2,57 x 60% = 1,542 is printed 1,55.
 * Counted lines must multiply exactly. Weighed lines may be off by 1 minor unit.
 */
object ReceiptCheck {
    fun toleranceFor(lines: List<ReceiptLine>): Long = lines.sumOf { it.discounts.size + (if (it.quantity.isCount) 0 else 1) }.toLong()

    fun check(
        lines: List<ReceiptLine>,
        paidTotalMinor: Long,
        vatRecapTtcMinor: Long? = null,
        declaredArticleCount: Int? = null,
    ): ReceiptCheckResult {
        val findings = mutableListOf<ReceiptFinding>()
        val difference = lines.sumOf { it.netMinor } - paidTotalMinor
        val tolerance = toleranceFor(lines)
        if (abs(difference) > tolerance) findings += ReceiptFinding.SumMismatch(difference, tolerance)
        for (line in lines) {
            val expected = if (line.quantity.isCount) line.quantity.count * line.unitPriceMinor else roundDiv(line.quantity.milli * line.unitPriceMinor, 1000)
            if (abs(expected - line.totalMinor) > (if (line.quantity.isCount) 0 else 1)) {
                findings += ReceiptFinding.QuantityTimesUnitMismatch(line.name, expected, line.totalMinor)
            }
            for (d in line.discounts) {
                val percent = d.percent ?: continue
                val ofUnit = roundDiv(line.unitPriceMinor * percent, 100)
                val ofTotal = roundDiv(line.totalMinor * percent, 100)
                if (abs(ofUnit - d.amountMinor) > 1 && abs(ofTotal - d.amountMinor) > 1) {
                    findings += ReceiptFinding.DiscountMismatch(line.name, percent, ofUnit, d.amountMinor)
                }
            }
        }
        if (vatRecapTtcMinor != null && vatRecapTtcMinor != paidTotalMinor) findings += ReceiptFinding.VatMismatch(vatRecapTtcMinor, paidTotalMinor)
        if (declaredArticleCount != null) {
            val counted = lines.sumOf { it.quantity.count }
            if (counted != declaredArticleCount) findings += ReceiptFinding.ArticleCountMismatch(counted, declaredArticleCount)
        }
        return ReceiptCheckResult(findings, difference)
    }

    /** Convenience for a whole receipt text: reads the VAT recap and the article count from [text] itself. */
    fun check(lines: List<ReceiptLine>, paidTotalMinor: Long, text: String, digits: Int = 2): ReceiptCheckResult =
        check(lines, paidTotalMinor, ReceiptLineItems.vatRecapTtcMinor(text, digits), ReceiptLineItems.declaredArticleCount(text))

    private fun roundDiv(n: Long, d: Long): Long = (n * 2 + d) / (d * 2)
}
