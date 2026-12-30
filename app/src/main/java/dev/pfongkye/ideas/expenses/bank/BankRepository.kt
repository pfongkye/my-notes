package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.ExpenseRepository
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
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

/** What [BankRepository.confirmAll] did: the drafts it confirmed with the expense each created, and how many it left alone. */
data class ConfirmAllResult(
    /** Draft id to the id of the expense created from it. */
    val confirmed: List<Pair<Long, Long>>,
    /** Drafts that look like an existing expense, or were no longer waiting. They stay for the user. */
    val skipped: Int,
    val events: List<BudgetAlertEvent>,
)

/**
 * What the user does with a draft. Only [confirm] writes an expense, and only with the form the user validated.
 * Each action works on a draft that is still PENDING, so a double tap does nothing the second time.
 */
class BankRepository(
    private val dao: BankDao,
    private val expenses: ExpenseRepository,
    /** Makes a batch all or nothing. Null (tests of single actions) runs the steps without a wrapping transaction. */
    private val db: IdeasDatabase? = null,
) {
    private val lock = Mutex()

    fun observeDrafts(): Flow<List<BankDraft>> = dao.observeDrafts().map { list -> list.map(BankDraft::of) }

    suspend fun draft(id: Long): BankDraft? = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING }?.let(BankDraft::of)

    /** The expense form's starting values for [draft]: bank amount, date and cleaned label, source BANK. */
    fun prefill(draft: BankDraft, categoryId: Long? = null, createdAt: Long = System.currentTimeMillis()) = ExpenseEntity(
        amountMinor = draft.amountMinor, currency = draft.currency, categoryId = categoryId, title = draft.label,
        dateDay = draft.dateDay, source = ExpenseSource.BANK, createdAt = createdAt,
    )

    /** The category a draft of this merchant starts with in the form: see [ExpenseRepository.rememberedCategory]. Never saved by itself. */
    suspend fun suggestedCategory(draft: BankDraft): Long? = expenses.rememberedCategory(draft.label)

    /** The expense a confirmed draft created, or null. Lets the caller ask about its category after [confirm]. */
    suspend fun expenseIdOf(id: Long): Long? = dao.transaction(id)?.takeIf { it.state == BankTxState.CONFIRMED }?.expenseId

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

    /**
     * Confirms every draft in [ids] that has no possible match, with the starting values of [prefill], in one transaction
     * off the main thread. A draft with a match is never confirmed: it may be a purchase already entered, so it stays for
     * the user (counted in `skipped`). Each draft is read again and must still be PENDING, so running this twice, or on a
     * draft confirmed meanwhile, creates no second expense.
     */
    suspend fun confirmAll(ids: List<Long>): ConfirmAllResult = withContext(Dispatchers.IO) {
        lock.withLock {
            val run: suspend () -> ConfirmAllResult = {
                val done = mutableListOf<Pair<Long, Long>>()
                val events = mutableListOf<BudgetAlertEvent>()
                var skipped = 0
                for (id in ids.distinct()) {
                    val row = dao.transaction(id)?.takeIf { it.state == BankTxState.PENDING && it.matchExpenseId == null }
                    if (row == null) { skipped++; continue }
                    val (expenseId, ev) = expenses.saveWithId(prefill(BankDraft.of(row)).copy(source = ExpenseSource.BANK))
                    dao.update(row.copy(state = BankTxState.CONFIRMED, expenseId = expenseId, matchExpenseId = null))
                    done += row.id to expenseId
                    events += ev
                }
                ConfirmAllResult(done, skipped, events)
            }
            db?.withTransaction { run() } ?: run()
        }
    }

    /**
     * Undoes [confirmAll]: deletes the expenses it created and puts their drafts back among the waiting ones, as
     * [reopen] does for a dismissed one. A draft whose expense was changed to another link meanwhile is left alone.
     */
    suspend fun undoConfirmAll(confirmed: List<Pair<Long, Long>>) = withContext(Dispatchers.IO) {
        lock.withLock {
            val run: suspend () -> Unit = {
                for ((draftId, expenseId) in confirmed) {
                    val row = dao.transaction(draftId)?.takeIf { it.state == BankTxState.CONFIRMED && it.expenseId == expenseId } ?: continue
                    val expense = expenses.expense(expenseId)
                    if (expense != null) {
                        expenses.delete(expense)
                        expenses.finalizeDelete(expense)
                    }
                    dao.update(row.copy(state = BankTxState.PENDING, expenseId = null))
                }
            }
            db?.withTransaction { run() } ?: run()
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
