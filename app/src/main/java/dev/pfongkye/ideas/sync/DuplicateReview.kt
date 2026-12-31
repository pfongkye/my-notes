package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.ExpenseRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * A received expense that looks like one this phone already has, next to that one. [syncId] identifies the held
 * expense in [DuplicateReview.keepBoth] and [DuplicateReview.merge]. [local] is null in the rare moment between the
 * local expense being deleted and the next sync releasing the held one; the screen can then offer "keep" only.
 */
data class DuplicatePair(
    val syncId: String,
    val incoming: WireExpense,
    val local: ExpenseEntity?,
    val localLineCount: Int,
    val receivedAt: Long,
) {
    val incomingLineCount: Int get() = incoming.lines.size
}

/**
 * The "Possible duplicates from household" list and its two decisions. The rules are in [SyncApplier]; a decision is
 * applied at once and, for a merge, reaches the other phones with the next sync (the loser is a tombstone with
 * `mergedInto`, stamped by the next `SyncLog.capture`).
 *
 * Conflicting decisions (one phone keeps both, another merges) end the same everywhere: a merge tombstone beats a live
 * version whatever the clocks say, so the merge wins on every phone. This is documented in the household guide.
 */
class DuplicateReview(
    private val database: IdeasDatabase,
    private val repository: ExpenseRepository,
    clock: () -> Long,
) {
    private val sync = database.syncDao()
    private val expenses = repository.dao
    private val applier = SyncApplier(database, repository, clock)

    /** The held expenses with the local expense each resembles, oldest first. Updates when either side changes. */
    fun pending(): Flow<List<DuplicatePair>> = sync.observeHeld().map { rows ->
        rows.mapNotNull { row ->
            val wire = runCatching { SyncCodec.decodeExpense(row.payload) }.getOrNull() ?: return@mapNotNull null
            val local = sync.record(row.matchesSyncId)?.takeIf { !it.deleted }?.expenseId?.let { expenses.expense(it) }
            DuplicatePair(row.syncId, wire, local, local?.let { expenses.receiptLines(it.id).size } ?: 0, row.receivedAt)
        }
    }

    /** How many are waiting, for the banner on the expenses screen. */
    fun count(): Flow<Int> = sync.observeHeldCount()

    /** Inserts the held expense next to the other one. Returns the budget alerts it raised. */
    suspend fun keepBoth(syncId: String): List<BudgetAlertEvent> = applier.keepBoth(syncId).alerts

    /**
     * Keeps the one with more product lines (a tie goes to the smaller sync id, see [SyncApplier.merge]) and deletes the
     * other for good, on every phone. Returns the budget alerts raised when the held expense won and was inserted.
     */
    suspend fun merge(syncId: String): List<BudgetAlertEvent> = applier.merge(syncId).alerts
}
