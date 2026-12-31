package dev.pfongkye.ideas.expenses.links

import dev.pfongkye.ideas.expenses.bank.BankLabel
import java.time.LocalDate

/** What the scorer needs to know about a receipt. Every field but the total and the date may be unknown. */
data class ReceiptFacts(
    /** The shop name, or the title of the receipt when the shop block was not read. */
    val merchant: String?,
    val town: String?,
    val postcode: String?,
    /** The day printed on the receipt. */
    val dateDay: Long?,
    val minuteOfDay: Int?,
    val totalMinor: Long?,
    val cardMinor: Long? = null,
    val voucherMinor: Long? = null,
    val cashMinor: Long? = null,
    val otherMinor: Long? = null,
    val discountMinor: Long? = null,
)

/** What the scorer needs to know about a bank movement. [minuteOfDay] is null when the bank gave no time, which is the usual case. */
data class BankFacts(val id: Long, val amountMinor: Long, val dateDay: Long, val label: String, val minuteOfDay: Int? = null)

/** Why a movement looks like the receipt. The screens turn each code into text, the domain holds no wording. */
enum class LinkReason { MERCHANT, DATE_IN_LABEL, SAME_DAY, DAYS_AFTER, AMOUNT_CARD, AMOUNT_AFTER_VOUCHERS, AMOUNT_TOTAL, AMOUNT_BELOW_TOTAL, SAME_TOWN, SAME_POSTCODE, TIME_CLOSE }

enum class LinkLevel { PROBABLE, POSSIBLE }

/** A movement that may be the payment of a receipt. [dayGap] is the bank date minus the receipt date, in days. */
data class LinkProposal(val bankTxId: Long, val score: Int, val level: LinkLevel, val reasons: List<LinkReason>, val dayGap: Int)

/**
 * Scores how likely a bank movement is the payment of a receipt. Pure: no database, no clock. A movement is never linked
 * from here, the score only orders what the user is asked about.
 *
 * Gates, each returns null: the movement is larger than the receipt total (a card cannot pay more than the receipt), the
 * receipt has no date, the shop does not match the label, or the booking date is outside the window. The window is the
 * receipt day up to 3 days later; when the label itself prints a dd/mm equal to the receipt day it is up to 7 days later.
 * A booking before the receipt day is never allowed.
 *
 * Points: shop 30, date 30 (label date) or 20, 16, 12, 8 for 0 to 3 days later, amount 30 (equals the card amount, or
 * the total minus voucher, cash and other payments) or 25 (equals the total with no breakdown) or 10 (lower than the
 * total: an unlisted meal voucher card or a discount), town or postcode of the receipt in the label 10, time within 45
 * minutes 5. Capped at 100. 70 and more is [LinkLevel.PROBABLE], 40 to 69 [LinkLevel.POSSIBLE], less is dropped.
 */
object ReceiptLinkScorer {
    const val PROBABLE_FROM = 70
    const val POSSIBLE_FROM = 40
    const val MAX_PROPOSALS = 3
    private const val WINDOW_DAYS = 3
    private const val LABEL_DATE_WINDOW_DAYS = 7
    private const val TIME_WINDOW_MINUTES = 45
    private val labelDate = Regex("""(?<!\d)(\d{1,2})[/.](\d{1,2})(?![\d])""")

    fun score(receipt: ReceiptFacts, bank: BankFacts): LinkProposal? {
        val total = receipt.totalMinor ?: return null
        val day = receipt.dateDay ?: return null
        if (bank.amountMinor <= 0 || bank.amountMinor > total) return null
        val merchant = receipt.merchant?.takeIf { it.isNotBlank() } ?: return null
        if (!(RetailerAliases.sameRetailer(merchant, bank.label) || BankLabel.similar(bank.label, merchant))) return null

        val gap = (bank.dateDay - day).toInt()
        val inLabel = labelDateEquals(bank.label, day)
        if (gap < 0 || gap > (if (inLabel) LABEL_DATE_WINDOW_DAYS else WINDOW_DAYS)) return null

        val reasons = mutableListOf(LinkReason.MERCHANT)
        var points = 30
        when {
            inLabel -> { points += 30; reasons += LinkReason.DATE_IN_LABEL }
            gap == 0 -> { points += 20; reasons += LinkReason.SAME_DAY }
            else -> { points += 20 - 4 * gap; reasons += LinkReason.DAYS_AFTER }
        }

        val hasBreakdown = receipt.voucherMinor != null || receipt.cashMinor != null || receipt.otherMinor != null
        val derivedCard = total - (receipt.voucherMinor ?: 0) - (receipt.cashMinor ?: 0) - (receipt.otherMinor ?: 0)
        when {
            receipt.cardMinor != null && bank.amountMinor == receipt.cardMinor -> { points += 30; reasons += LinkReason.AMOUNT_CARD }
            hasBreakdown && bank.amountMinor == derivedCard -> { points += 30; reasons += LinkReason.AMOUNT_AFTER_VOUCHERS }
            bank.amountMinor == total && !hasBreakdown -> { points += 25; reasons += LinkReason.AMOUNT_TOTAL }
            bank.amountMinor < total -> { points += 10; reasons += LinkReason.AMOUNT_BELOW_TOTAL }
            else -> Unit
        }

        val words = " ${RetailerAliases.normalise(bank.label)} "
        val town = receipt.town?.let(RetailerAliases::normalise)?.takeIf { it.isNotEmpty() }
        val postcode = receipt.postcode?.trim()?.takeIf { it.isNotEmpty() }
        when {
            town != null && " $town " in words -> { points += 10; reasons += LinkReason.SAME_TOWN }
            postcode != null && " $postcode " in words -> { points += 10; reasons += LinkReason.SAME_POSTCODE }
        }

        val rm = receipt.minuteOfDay
        val bm = bank.minuteOfDay
        if (rm != null && bm != null && gap == 0 && kotlin.math.abs(rm - bm) <= TIME_WINDOW_MINUTES) { points += 5; reasons += LinkReason.TIME_CLOSE }

        val score = points.coerceAtMost(100)
        val level = when {
            score >= PROBABLE_FROM -> LinkLevel.PROBABLE
            score >= POSSIBLE_FROM -> LinkLevel.POSSIBLE
            else -> return null
        }
        return LinkProposal(bank.id, score, level, reasons, gap)
    }

    /** The best [limit] movements for [receipt]: highest score first, then the smaller date gap, then the smaller id. */
    fun best(receipt: ReceiptFacts, banks: List<BankFacts>, limit: Int = MAX_PROPOSALS): List<LinkProposal> =
        banks.mapNotNull { score(receipt, it) }
            .sortedWith(compareByDescending<LinkProposal> { it.score }.thenBy { it.dayGap }.thenBy { it.bankTxId })
            .take(limit)

    /** True when [label] prints a dd/mm that is the day and month of the receipt day [epochDay]. */
    private fun labelDateEquals(label: String, epochDay: Long): Boolean {
        val d = LocalDate.ofEpochDay(epochDay)
        return labelDate.findAll(label).any { it.groupValues[1].toInt() == d.dayOfMonth && it.groupValues[2].toInt() == d.monthValue }
    }
}
