package dev.pfongkye.ideas.expenses.links

import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity
import dev.pfongkye.ideas.data.PendingReceiptEntity
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.bank.BankMatcher

/** A receipt that can be linked: a read receipt not yet saved, or a saved receipt expense. */
sealed interface ReceiptRef {
    data class Pending(val id: String) : ReceiptRef
    data class Saved(val expenseId: Long) : ReceiptRef
}

/** A receipt as the list of receipts to link shows it. [key] is what a rejection remembers: the file hash, else the draft id. */
data class LinkableReceipt(val ref: ReceiptRef, val key: String, val facts: ReceiptFacts)

/** A movement offered for a receipt, with the movement itself so the screen can show its label, amount and date. */
data class ProposedBank(val proposal: LinkProposal, val tx: BankTransactionEntity)

/** The best movements for one receipt, best first. Never empty. */
data class ReceiptLinkSuggestion(val receipt: LinkableReceipt, val banks: List<ProposedBank>) {
    val best: ProposedBank get() = banks.first()
}

/**
 * Works out, on demand from the database, which bank movements may be the payment of which receipts. Nothing is stored
 * but the pairs the user rejected. A pair is left out when it was rejected, when the receipt is a saved expense that the
 * older "Link to existing bank draft?" offer ([BankMatcher]) already handles (same amount, close date, similar merchant),
 * or when the movement is already linked or dismissed (those are not candidates, see [BankDao.receiptLinkCandidates]).
 */
class ReceiptLinkProposals(private val expenses: ExpenseRepository, private val bankDao: BankDao) {
    suspend fun compute(): List<ReceiptLinkSuggestion> {
        val currency = expenses.currency()
        val banks = bankDao.receiptLinkCandidates().filter { it.currency == currency && it.amountMinor > 0 }
        if (banks.isEmpty()) return emptyList()
        val rejected = bankDao.linkRejections().map { it.receiptKey to it.bankTxId }.toSet()
        val byId = banks.associateBy { it.id }
        val dao = expenses.dao

        val receipts = dao.linkablePendingReceipts().mapNotNull { row -> pendingReceipt(row) } +
            dao.linkableReceiptExpenses().mapNotNull { e -> savedReceipt(e, dao.receiptInfo(e.id)) }

        return receipts.mapNotNull { receipt ->
            val savedId = (receipt.ref as? ReceiptRef.Saved)?.expenseId
            val offeredByDialog = savedId?.let { handledByDialog(it) }.orEmpty()
            val facts = banks.filter { (receipt.key to it.id) !in rejected && it.id !in offeredByDialog && (savedId == null || it.matchExpenseId != savedId) }
                .map { BankFacts(it.id, it.amountMinor, it.dateDay, it.label) }
            val best = ReceiptLinkScorer.best(receipt.facts, facts)
            if (best.isEmpty()) null else ReceiptLinkSuggestion(receipt, best.map { ProposedBank(it, byId.getValue(it.bankTxId)) })
        }.sortedWith(compareByDescending<ReceiptLinkSuggestion> { it.best.proposal.score }.thenBy { it.receipt.key })
    }

    /** The ids of the drafts the older dialog offers for the saved expense [expenseId]. */
    private suspend fun handledByDialog(expenseId: Long): Set<Long> {
        val expense = expenses.expense(expenseId) ?: return emptySet()
        return BankMatcher.draftsFor(bankDao, expense).map { it.id }.toSet()
    }

    private fun pendingReceipt(row: PendingReceiptEntity): LinkableReceipt? {
        val day = row.dateDay ?: return null
        val facts = ReceiptFacts(
            merchant = row.storeName ?: row.title, town = row.storeTown, postcode = row.storePostcode, dateDay = day,
            minuteOfDay = row.receiptMinute, totalMinor = row.receiptTotalMinor ?: row.amountMinor,
            cardMinor = row.payCardMinor, voucherMinor = row.payVoucherMinor, cashMinor = row.payCashMinor,
            otherMinor = row.payOtherMinor, discountMinor = row.discountMinor,
        )
        return LinkableReceipt(ReceiptRef.Pending(row.id), row.contentHash ?: row.id, facts)
    }

    private fun savedReceipt(expense: ExpenseEntity, info: ExpenseReceiptInfoEntity?): LinkableReceipt? {
        info ?: return null
        val facts = ReceiptFacts(
            merchant = info.storeName ?: expense.title, town = info.storeTown, postcode = info.storePostcode,
            dateDay = info.receiptDay ?: expense.dateDay, minuteOfDay = info.receiptMinute,
            totalMinor = info.receiptTotalMinor ?: expense.amountMinor,
            cardMinor = info.payCardMinor, voucherMinor = info.payVoucherMinor, cashMinor = info.payCashMinor,
            otherMinor = info.payOtherMinor, discountMinor = info.discountMinor,
        )
        return LinkableReceipt(ReceiptRef.Saved(expense.id), info.contentHash ?: "expense:${expense.id}", facts)
    }
}
