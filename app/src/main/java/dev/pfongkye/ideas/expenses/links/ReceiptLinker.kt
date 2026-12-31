package dev.pfongkye.ideas.expenses.links

import androidx.room.withTransaction
import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.PendingReceiptEntity
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.data.ReceiptLinkRejectionEntity
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.bank.BankLabel
import dev.pfongkye.ideas.expenses.toLine
import dev.pfongkye.ideas.expenses.toPendingEntities
import java.util.UUID

/** What [ReceiptLinker.link] did. */
sealed interface LinkOutcome {
    /** [expenseId] is the one expense left. [events] are the budgets it crossed, as after a save. */
    data class Linked(val expenseId: Long, val events: List<BudgetAlertEvent>) : LinkOutcome

    /** The receipt was saved, discarded or linked meanwhile. */
    data object ReceiptGone : LinkOutcome

    /** The movement was dismissed, linked or confirmed with an expense that is not a bank one meanwhile. */
    data object BankGone : LinkOutcome
}

/** What [ReceiptLinker.unlink] did. */
sealed interface UnlinkOutcome {
    /** The receipt is a read receipt again, waiting under [pendingId]. */
    data class Unlinked(val pendingId: String) : UnlinkOutcome

    /** The expense has no linked receipt. */
    data object NotLinked : UnlinkOutcome
}

/**
 * Links a receipt to a bank movement after the user said yes, and undoes it. Exactly one expense remains, with the
 * amount the bank took: the receipt total, the voucher, cash and discount amounts are kept next to it
 * ([ExpenseReceiptInfoEntity]), never in the amount, so budgets and the household keep seeing what the card paid.
 *
 * It runs inside [ExpenseRepository.writeLocal], so it holds the save lock like any save, checks the budgets of what it
 * touched, and leaves the sync triggers on: the household sees an edit for the expense that stays and a delete for the
 * one that goes. [db] makes the steps one transaction; null (tests of single steps) runs them one by one.
 */
class ReceiptLinker(
    private val expenses: ExpenseRepository,
    private val bankDao: BankDao,
    private val db: IdeasDatabase? = null,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    private val dao get() = expenses.dao

    private suspend fun <T> inTransaction(block: suspend () -> T): T = db?.withTransaction { block() } ?: block()

    /** What link needs from the receipt, whichever side it comes from. */
    private class Source(
        val receiptPath: String,
        val lines: List<ReceiptLine>,
        val categoryId: Long?,
        val title: String?,
        val info: ExpenseReceiptInfoEntity,
        val pendingId: String?,
        val expense: ExpenseEntity?,
    )

    private suspend fun source(ref: ReceiptRef): Source? = when (ref) {
        is ReceiptRef.Pending -> dao.pendingReceipt(ref.id)?.takeIf { it.state == PendingReceiptState.DONE }?.let { row ->
            val info = expenses.receiptInfoOf(row, 0) ?: ExpenseReceiptInfoEntity(expenseId = 0, contentHash = row.contentHash, receiptDay = row.dateDay)
            val categoryId = row.categoryId ?: row.categoryKey?.let { key -> dao.categories().firstOrNull { it.key == key && !it.archived }?.id }
            Source(row.receiptPath, dao.pendingLines(row.id).map { it.toLine() }, categoryId, row.storeName ?: row.title, info, row.id, null)
        }
        is ReceiptRef.Saved -> dao.expense(ref.expenseId)?.let { e ->
            val info = dao.receiptInfo(e.id)
            val path = e.receiptPath
            if (info == null || info.bankTxId != null || info.linkedAt != null || path == null) null
            else Source(path, expenses.linesOf(e.id), e.categoryId, info.storeName ?: e.title, info, null, e)
        }
    }

    /**
     * Links [ref] to the movement [bankTxId]. A draft becomes a confirmed expense with the bank amount and date; an
     * expense that came from the bank gets the receipt file and lines. A saved receipt expense is removed (its file moves
     * to the survivor, its category too when the survivor has none).
     */
    suspend fun link(ref: ReceiptRef, bankTxId: Long): LinkOutcome {
        val (outcome, events) = expenses.writeLocal { writer ->
            inTransaction {
                val src = source(ref) ?: return@inTransaction LinkOutcome.ReceiptGone
                val tx = bankDao.transaction(bankTxId) ?: return@inTransaction LinkOutcome.BankGone
                val survivorId = when (tx.state) {
                    BankTxState.PENDING -> {
                        val category = src.categoryId ?: expenses.rememberedCategory(src.title ?: BankLabel.clean(tx.label))
                        val expense = ExpenseEntity(
                            amountMinor = tx.amountMinor, currency = tx.currency, categoryId = category,
                            title = src.title?.takeIf { it.isNotBlank() } ?: BankLabel.clean(tx.label).ifBlank { tx.label },
                            dateDay = tx.dateDay, source = ExpenseSource.BANK, receiptPath = src.receiptPath, createdAt = now(),
                        )
                        val id = writer.save(expense, src.lines, emptyList(), null)
                        bankDao.update(tx.copy(state = BankTxState.CONFIRMED, expenseId = id, matchExpenseId = null))
                        id
                    }
                    BankTxState.CONFIRMED -> {
                        val old = tx.expenseId?.let { dao.expense(it) }?.takeIf { it.source == ExpenseSource.BANK && dao.receiptInfo(it.id) == null }
                            ?: return@inTransaction LinkOutcome.BankGone
                        val defaultId = dao.categories().firstOrNull { it.key == ExpenseRepository.DEFAULT_CATEGORY_KEY }?.id
                        val category = if (old.categoryId == null || old.categoryId == defaultId) src.categoryId ?: old.categoryId else old.categoryId
                        if (old.receiptPath != null && old.receiptPath != src.receiptPath) writer.deletedReceipts += old.receiptPath
                        // A receipt that read no product keeps the lines the expense already has, as a new reading does.
                        val lines = src.lines.ifEmpty { expenses.linesOf(old.id) }
                        val id = writer.save(old.copy(receiptPath = src.receiptPath, categoryId = category), lines, emptyList(), old)
                        // The save replaces the expense row, which sets the movement's expense columns to null.
                        bankDao.update(tx.copy(expenseId = id))
                        id
                    }
                    else -> return@inTransaction LinkOutcome.BankGone
                }
                // The receipt expense goes, its file stays with the survivor (nothing is queued for deletion).
                src.expense?.let {
                    writer.touch(it)
                    dao.deleteExpense(it)
                }
                dao.putReceiptInfo(src.info.copy(expenseId = survivorId, bankTxId = tx.id, linkedAt = now()))
                src.pendingId?.let { dao.deletePendingReceipt(it) }
                LinkOutcome.Linked(survivorId, emptyList())
            }
        }
        return if (outcome is LinkOutcome.Linked) outcome.copy(events = events) else outcome
    }

    /**
     * Remembers that [receiptKey] and the movement [bankTxId] are not the same purchase. The key is the content hash, so
     * it survives saving the receipt. A receipt without a hash (a camera photo) is keyed by its draft id and then by
     * `expense:<id>`, so a rejection of such a receipt is forgotten once it is saved. Accepted: imports always have a hash.
     */
    suspend fun reject(receiptKey: String, bankTxId: Long) = bankDao.rejectLink(ReceiptLinkRejectionEntity(receiptKey, bankTxId))

    /**
     * Undoes a link: the expense stays (bank amount, title, category) but loses its lines and its receipt, which becomes a
     * read receipt again with its parsed data so it can be linked to another movement. The pair is rejected, so it is not
     * proposed again.
     */
    suspend fun unlink(expenseId: Long): UnlinkOutcome = expenses.writeLocal { writer ->
        inTransaction {
            val info = dao.receiptInfo(expenseId)?.takeIf { it.linkedAt != null } ?: return@inTransaction UnlinkOutcome.NotLinked
            val expense = dao.expense(expenseId) ?: return@inTransaction UnlinkOutcome.NotLinked
            val path = expense.receiptPath ?: return@inTransaction UnlinkOutcome.NotLinked
            val lines = expenses.linesOf(expenseId)
            val id = UUID.randomUUID().toString()
            val time = now()
            dao.putPendingReceipt(
                PendingReceiptEntity(
                    id = id, receiptPath = path, state = PendingReceiptState.DONE, contentHash = info.contentHash,
                    amountMinor = info.receiptTotalMinor ?: expense.amountMinor, title = info.storeName ?: expense.title,
                    categoryId = expense.categoryId, dateDay = info.receiptDay ?: expense.dateDay,
                    storeName = info.storeName, storeAddress = info.storeAddress, storePostcode = info.storePostcode, storeTown = info.storeTown,
                    receiptMinute = info.receiptMinute, receiptTotalMinor = info.receiptTotalMinor,
                    payCardMinor = info.payCardMinor, payVoucherMinor = info.payVoucherMinor, payCashMinor = info.payCashMinor,
                    payOtherMinor = info.payOtherMinor, discountMinor = info.discountMinor, createdAt = time, updatedAt = time,
                ),
            )
            dao.insertPendingLines(lines.toPendingEntities(id))
            val movement = info.bankTxId?.let { bankDao.transaction(it) }
            writer.save(expense.copy(receiptPath = null), emptyList(), emptyList(), expense)
            // The save replaces the expense row, which sets the movement's expense columns to null: put them back.
            movement?.let { bankDao.update(it) }
            dao.deleteReceiptInfo(expenseId)
            info.bankTxId?.let { bankDao.rejectLink(ReceiptLinkRejectionEntity(info.contentHash ?: id, it)) }
            UnlinkOutcome.Unlinked(id)
        }
    }.first
}
