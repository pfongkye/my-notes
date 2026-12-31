package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity
import dev.pfongkye.ideas.expenses.links.LinkLevel
import dev.pfongkye.ideas.expenses.links.LinkProposal
import dev.pfongkye.ideas.expenses.links.LinkReason
import dev.pfongkye.ideas.expenses.links.LinkableReceipt
import dev.pfongkye.ideas.expenses.links.ProposedBank
import dev.pfongkye.ideas.expenses.links.ReceiptFacts
import dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion
import dev.pfongkye.ideas.expenses.links.ReceiptRef
import java.time.LocalDate

/** Made-up receipt and bank data for the receipt import screens: a shop receipt of 47.80 paid 15.00 by lunch card and 32.80 by card. */
internal object ReceiptImportFixtures {
    val receiptDay: Long = LocalDate.of(2025, 3, 12).toEpochDay()

    val facts = ReceiptFacts(
        merchant = "Intermarche", town = "Exampleville", postcode = "00000", dateDay = receiptDay, minuteOfDay = 12 * 60 + 41,
        totalMinor = 4_780, cardMinor = 3_280, voucherMinor = 1_500, discountMinor = 320,
    )

    private fun tx(id: Long, label: String, amount: Long, day: Long) = BankTransactionEntity(
        id = id, accountRef = "a", fingerprint = "f$id", status = "BOOK", amountMinor = amount, currency = "EUR", dateDay = day,
        label = label, createdAt = 0, updatedAt = 0,
    )

    val best = ProposedBank(
        LinkProposal(1, 100, LinkLevel.PROBABLE, listOf(LinkReason.MERCHANT, LinkReason.DATE_IN_LABEL, LinkReason.AMOUNT_AFTER_VOUCHERS, LinkReason.SAME_TOWN), 0),
        tx(1, "CB INTERMARCHE 12/03 EXAMPLEVILLE", 3_280, receiptDay),
    )
    val second = ProposedBank(
        LinkProposal(2, 58, LinkLevel.POSSIBLE, listOf(LinkReason.MERCHANT, LinkReason.DAYS_AFTER, LinkReason.AMOUNT_BELOW_TOTAL), 2),
        tx(2, "CB INTERMARCHE", 2_150, receiptDay + 2),
    )
    val third = ProposedBank(
        LinkProposal(3, 48, LinkLevel.POSSIBLE, listOf(LinkReason.MERCHANT, LinkReason.DAYS_AFTER, LinkReason.AMOUNT_BELOW_TOTAL), 3),
        tx(3, "ITM SA", 900, receiptDay + 3),
    )

    val suggestion = ReceiptLinkSuggestion(LinkableReceipt(ReceiptRef.Pending("p1"), "hash-1", facts), listOf(best, second, third))
    val single = ReceiptLinkSuggestion(LinkableReceipt(ReceiptRef.Pending("p1"), "hash-1", facts), listOf(best))

    val info = ExpenseReceiptInfoEntity(
        expenseId = 7, contentHash = "hash-1", storeName = "Intermarche", storeTown = "Exampleville", storePostcode = "00000",
        receiptDay = receiptDay, receiptMinute = 12 * 60 + 41, receiptTotalMinor = 4_780, payCardMinor = 3_280, payVoucherMinor = 1_500,
        discountMinor = 320, bankTxId = 1, linkedAt = 1,
    )
}
