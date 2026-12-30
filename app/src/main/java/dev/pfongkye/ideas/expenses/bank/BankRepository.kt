package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A bank movement waiting for the user, as the screens see it. */
data class BankDraft(
    val id: Long,
    val amountMinor: Long,
    val currency: String,
    val dateDay: Long,
    val label: String,
    /** False while the bank still calls it pending: the amount or the date can still change. */
    val booked: Boolean,
    /** An existing expense that looks like the same purchase, or null. */
    val matchExpenseId: Long?,
) {
    companion object {
        fun of(e: BankTransactionEntity) = BankDraft(e.id, e.amountMinor, e.currency, e.dateDay, e.label, e.status == "BOOK", e.matchExpenseId)
    }
}

/**
 * What the user does with a draft. Only [confirm] writes an expense, and only with the form the user validated.
 * Each action works on a draft that is still PENDING, so a double tap does nothing the second time.
 */
class BankRepository(private val dao: BankDao, private val expenses: ExpenseRepository) {
    private val lock = Mutex()

    fun observeDrafts(): Flow<List<BankDraft>> = dao.observeDrafts().map { list -> list.map(BankDraft::of) }

    suspend fun draft(id: Long): BankDraft? = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING }?.let(BankDraft::of)

    /** The expense form's starting values for [draft]: bank amount, date and cleaned label, source BANK. */
    fun prefill(draft: BankDraft, categoryId: Long? = null, createdAt: Long = System.currentTimeMillis()) = ExpenseEntity(
        amountMinor = draft.amountMinor, currency = draft.currency, categoryId = categoryId, title = draft.label,
        dateDay = draft.dateDay, source = ExpenseSource.BANK, createdAt = createdAt,
    )

    /**
     * Saves [expense] (the form the user confirmed, possibly edited) as a new expense with source BANK and marks the
     * draft CONFIRMED. Returns null when the draft is no longer waiting. A failed save puts the draft back.
     */
    suspend fun confirm(id: Long, expense: ExpenseEntity): List<BudgetAlertEvent>? = lock.withLock {
        val row = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING } ?: return@withLock null
        dao.update(row.copy(state = BankTxState.CONFIRMED))
        try {
            val (expenseId, events) = expenses.saveWithId(expense.copy(id = 0, source = ExpenseSource.BANK))
            dao.update(row.copy(state = BankTxState.CONFIRMED, expenseId = expenseId, matchExpenseId = null))
            events
        } catch (e: Exception) {
            dao.update(row)
            throw e
        }
    }

    /** Refuses the movement. It is remembered, so the next sync does not bring it back. */
    suspend fun dismiss(id: Long): Boolean = lock.withLock {
        val row = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING } ?: return@withLock false
        dao.update(row.copy(state = BankTxState.DISMISSED, matchExpenseId = null))
        true
    }

    /** Puts a dismissed movement back among the drafts (undo). */
    suspend fun reopen(id: Long): Boolean = lock.withLock {
        val row = dao.transaction(id)?.takeIf { it.state == BankTxState.DISMISSED } ?: return@withLock false
        dao.update(row.copy(state = BankTxState.PENDING))
        true
    }

    /**
     * Says the movement is the payment of [expenseId], which already exists. No expense is created. False when the draft
     * is gone, the expense does not exist, or another movement is already attached to it.
     */
    suspend fun link(id: Long, expenseId: Long): Boolean = lock.withLock {
        val row = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING } ?: return@withLock false
        if (expenses.expense(expenseId) == null || dao.attachedCount(expenseId) > 0) return@withLock false
        dao.update(row.copy(state = BankTxState.LINKED, expenseId = expenseId, matchExpenseId = null))
        true
    }

    /**
     * Drafts that a just saved expense (for example from a receipt scan) can be the same purchase as: same amount, a
     * close date, a similar merchant. The receipt save path never links them by itself; the screen offers
     * [link] and the user decides, so a receipt is never merged silently.
     */
    suspend fun draftsFor(expense: ExpenseEntity): List<BankDraft> = BankMatcher.draftsFor(dao, expense).map(BankDraft::of)
}
