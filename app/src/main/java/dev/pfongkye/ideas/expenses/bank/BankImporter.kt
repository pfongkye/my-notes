package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import dev.pfongkye.ideas.data.BankTransactionEntity
import dev.pfongkye.ideas.data.BankTxState
import kotlin.math.abs

/** What one import did. */
data class ImportCounts(val created: Int = 0, val updated: Int = 0, val unchanged: Int = 0) {
    operator fun plus(o: ImportCounts) = ImportCounts(created + o.created, updated + o.updated, unchanged + o.unchanged)
}

/**
 * Turns mapped debits into drafts, once. Nothing here creates an expense: a debit becomes a PENDING row that the user
 * confirms, edits, links or dismisses (see [BankRepository]).
 *
 * The same movement is recognised, in this order, by the bank's id, by its content (amount, currency, date, merchant)
 * when the row has no id, and, for a movement that is now booked, by a pending row with the same amount and a similar
 * merchant within 3 days. So a movement the bank first calls PDNG and later BOOK updates one draft, never two. Rows
 * the user already confirmed, linked or dismissed are never brought back. Two identical purchases the same day with no
 * bank id are read as one (a known limit: the bank gives nothing to tell them apart).
 */
class BankImporter(private val dao: BankDao, private val now: () -> Long = { System.currentTimeMillis() }) {
    suspend fun import(accountRef: String, txs: List<BankTx>): ImportCounts {
        var counts = ImportCounts()
        for (tx in txs) {
            val existing = find(accountRef, tx)
            counts += if (existing == null) create(accountRef, tx) else refresh(existing, tx)
        }
        return counts
    }

    private suspend fun find(ref: String, tx: BankTx): BankTransactionEntity? {
        tx.extKey?.let { key -> dao.byExtKey(ref, key)?.let { return it } }
        // A row that has its own id is another movement, even with the same content.
        dao.byFingerprint(ref, tx.fingerprint())?.takeIf { tx.extKey == null || it.extKey == null }?.let { return it }
        if (!tx.booked) return null
        return dao.pendingByAmount(ref, tx.amountMinor, tx.currency)
            .filter { abs(it.dateDay - tx.dateDay) <= PENDING_DAYS && BankLabel.similar(it.label, tx.label) }
            .minByOrNull { abs(it.dateDay - tx.dateDay) }
    }

    private suspend fun create(ref: String, tx: BankTx): ImportCounts {
        val time = now()
        val match = BankMatcher.expenseFor(dao, tx.amountMinor, tx.currency, tx.dateDay, tx.label)
        dao.insert(
            BankTransactionEntity(
                accountRef = ref, extKey = tx.extKey, fingerprint = tx.fingerprint(), status = tx.status,
                amountMinor = tx.amountMinor, currency = tx.currency, dateDay = tx.dateDay, label = tx.label,
                matchExpenseId = match?.id, createdAt = time, updatedAt = time,
            ),
        )
        return ImportCounts(created = 1)
    }

    private suspend fun refresh(row: BankTransactionEntity, tx: BankTx): ImportCounts {
        // A booked movement never goes back to pending.
        val status = if (row.status == "BOOK") "BOOK" else tx.status
        val key = row.extKey ?: tx.extKey
        var next = row.copy(status = status, extKey = key, updatedAt = now())
        // The user's draft follows the bank until the user acts on it.
        if (row.state == BankTxState.PENDING) {
            val date = if (row.status == "PDNG" && tx.booked) tx.dateDay else row.dateDay
            val match = row.matchExpenseId ?: BankMatcher.expenseFor(dao, tx.amountMinor, tx.currency, date, tx.label)?.id
            next = next.copy(dateDay = date, fingerprint = tx.fingerprint().takeIf { date == tx.dateDay } ?: row.fingerprint, matchExpenseId = match)
        }
        val changed = next.copy(updatedAt = row.updatedAt) != row
        if (changed) dao.update(next)
        return if (changed) ImportCounts(updated = 1) else ImportCounts(unchanged = 1)
    }

    private companion object {
        const val PENDING_DAYS = 3L
    }
}
