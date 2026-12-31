package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SyncDao
import dev.pfongkye.ideas.data.SyncHeldEntity
import dev.pfongkye.ideas.data.SyncMetaEntity
import dev.pfongkye.ideas.data.SyncRecordEntity
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.CategoryMatcher
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ProductNormaliser
import dev.pfongkye.ideas.expenses.SimilarExpenses
import dev.pfongkye.ideas.expenses.bank.BankMatcher
import dev.pfongkye.ideas.data.ExpenseEntity
import java.util.UUID
import kotlin.math.abs

/** What one batch (or one review decision) changed. The counts feed `SyncReport`; [alerts] go to the notifier. */
data class ApplyResult(
    val added: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
    val held: Int = 0,
    val categoriesCreated: Int = 0,
    val alerts: List<BudgetAlertEvent> = emptyList(),
)

/**
 * When is a received expense "one we already have" although its sync id is new? The same purchase typed on two phones
 * has two ids. Rule: same currency and amount, dates at most [DAY_WINDOW] days apart, and a similar merchant.
 */
internal object DuplicateRules {
    const val DAY_WINDOW = 2L

    /**
     * [SimilarExpenses.similarKeys] on the merchant keys. A title with nothing to compare (empty key) matches nothing,
     * except an identical title on both sides, so two expenses titled "???" are not all duplicates of each other.
     */
    fun sameMerchant(a: String, b: String): Boolean {
        val ka = SimilarExpenses.merchantKey(a)
        val kb = SimilarExpenses.merchantKey(b)
        if (ka.isEmpty() && kb.isEmpty()) {
            val na = plain(a)
            return na.isNotEmpty() && na == plain(b)
        }
        return SimilarExpenses.similarKeys(ka, kb)
    }

    private fun plain(title: String) = ProductNormaliser.key(title).ifEmpty { title.trim().lowercase() }
}

/**
 * The in-memory copy of `sync_meta` used while a batch is applied: the next log number and the clock, saved once at the
 * end of the same transaction.
 */
internal class LogCursor private constructor(private val dao: SyncDao, private var meta: SyncMetaEntity) {
    fun nextSeq(): Long {
        meta = meta.copy(seq = meta.seq + 1)
        return meta.seq
    }

    /** Merges a received version into the local clock (standard HLC receive, a far future wall is clamped). */
    fun receive(remote: Hlc, now: Long) {
        val next = Hlc(meta.hlcWall, meta.hlcCounter, meta.deviceId).receive(remote, now)
        meta = meta.copy(hlcWall = next.wall, hlcCounter = next.counter)
    }

    suspend fun save() = dao.putMeta(meta)

    companion object {
        suspend fun load(dao: SyncDao) = LogCursor(dao, dao.meta() ?: SyncMetaEntity(1, UUID.randomUUID().toString(), "", 0, 0, 0))
    }
}

/**
 * Applies what other phones sent, and the decisions the user takes about duplicates. Everything runs through
 * [ExpenseRepository.writeSynced]: all write locks first, then one transaction with the sync guard on, so a batch is
 * all or nothing, the cursor moves with it, and the triggers do not mistake it for a local edit.
 *
 * The rules (design: "Clock and log", "Dedup and merge", "Categories and products on receive"):
 * - A known sync id is an update. The version with the higher clock wins, live or tombstone, ties and older versions
 *   are ignored without a new log number. A merge tombstone (`mergedInto`) beats everything that is not one, whatever
 *   the clocks say, so all phones end with the same answer to "was it merged". Between two merge tombstones the higher
 *   clock wins.
 * - A new sync id that looks like a local expense ([DuplicateRules]) is held for review, not inserted.
 * - Every applied version gets the next local log number and `from_peer`, which is what lets A reach C through B.
 * - Categories are matched by builtin key, then by comparable name, else created. Product lines go through the
 *   repository, so they link to products like a local receipt does. The receipt file is never synced.
 * - Known limit, categories: they travel by builtin key or name. A rename or recolour sends nothing (no expense row
 *   changes), so a later edit of an expense in the renamed category creates a second category on the other phones.
 *   Matching by a stable category id would need a new column on `expense_category`; not done in v1, documented.
 * - Known limit, clocks: the stored version is the sender's `wire.hlc`, not clamped, so every phone holds the same
 *   string and the comparison stays the same everywhere. Only the local clock is clamped (see [Hlc.receive]). A phone
 *   with a clock far ahead wins concurrent edits until the expense is edited again, which is stamped above it.
 * - A received expense never prompts for a merchant category, never learns one, and never feeds "things already bought".
 */
class SyncApplier(
    database: IdeasDatabase,
    private val repository: ExpenseRepository,
    private val clock: () -> Long,
) {
    private val sync = database.syncDao()
    private val expenses = repository.dao
    private val bank = database.bankDao()

    private class Tally {
        var added = 0
        var updated = 0
        var deleted = 0
        var held = 0
        var categories = 0
    }

    private class Ctx(val writer: ExpenseRepository.SyncedWriter, val cursor: LogCursor, val now: Long, val peerId: String?, val tally: Tally = Tally())

    private fun Tally.result(alerts: List<BudgetAlertEvent>) = ApplyResult(added, updated, deleted, held, categories, alerts)

    /**
     * Applies [batch] from the phone [peerId] and moves the cursor of that phone to the end of the batch, in one
     * transaction. An exception (a corrupt record) leaves everything as it was. Applying the same batch again changes
     * nothing, which is what makes an interrupted session safe to repeat.
     */
    suspend fun apply(peerId: String, peerEpoch: String, batch: Batch): ApplyResult {
        if (batch.upToSeq < 0) throw SyncError.Corrupt("bad cursor")
        val tally = Tally()
        val (_, alerts) = repository.writeSynced { writer ->
            val c = Ctx(writer, LogCursor.load(sync), clock(), peerId, tally)
            for (wire in batch.records) applyOne(c, wire)
            reevaluateHeld(c)
            sync.peer(peerId)?.let { sync.putPeer(it.copy(epoch = peerEpoch, pulledSeq = batch.upToSeq, lastSeen = c.now)) }
            c.cursor.save()
        }
        return tally.result(alerts)
    }

    private fun isMerge(w: WireExpense) = w.deleted && w.mergedInto != null

    /** True when [w] replaces what is stored: merge tombstones first, then the clock. */
    private fun outranks(w: WireExpense, local: SyncRecordEntity): Boolean {
        val remoteMerge = isMerge(w)
        val localMerge = local.mergedInto != null
        return if (remoteMerge != localMerge) remoteMerge else w.hlc > local.hlc
    }

    private suspend fun applyOne(c: Ctx, wire: WireExpense) {
        val remote = Hlc.decode(wire.hlc) ?: throw SyncError.Corrupt("bad version")
        if (wire.syncId.isEmpty() || wire.mergedInto == wire.syncId) throw SyncError.Corrupt("bad record")
        c.cursor.receive(remote, c.now)
        val local = sync.record(wire.syncId)
        if (local == null) {
            createFrom(c, wire)
            return
        }
        if (!outranks(wire, local)) return
        when {
            wire.deleted -> remove(c, wire, local)
            local.held -> {
                // A newer version of an expense waiting for review: keep the newest text, stay held.
                sync.held(wire.syncId)?.let { sync.putHeld(it.copy(payload = SyncCodec.encodeExpense(wire))) }
                sync.putRecord(local.copy(hlc = wire.hlc, fromPeer = c.peerId))
            }
            else -> update(c, wire, local)
        }
    }

    /** A sync id this phone has never seen. */
    private suspend fun createFrom(c: Ctx, wire: WireExpense) {
        if (wire.deleted) {
            // Kept so that an older live version arriving later through another phone loses.
            sync.putRecord(
                SyncRecordEntity(wire.syncId, null, wire.hlc, deleted = true, deletedAt = c.now, mergedInto = wire.mergedInto, seq = c.cursor.nextSeq(), fromPeer = c.peerId),
            )
            return
        }
        val match = duplicatesOf(wire, c.peerId).firstOrNull()
        if (match != null) {
            sync.putHeld(SyncHeldEntity(wire.syncId, match.second, SyncCodec.encodeExpense(wire), c.now))
            sync.putRecord(SyncRecordEntity(wire.syncId, null, wire.hlc, seq = 0, fromPeer = c.peerId, held = true))
            c.tally.held++
            return
        }
        insertLive(c, wire, null, c.peerId)
        c.tally.added++
    }

    /** Turns the local expense of [local] into a tombstone with the version of [wire]. */
    private suspend fun remove(c: Ctx, wire: WireExpense, local: SyncRecordEntity) {
        val winner = wire.mergedInto?.let { sync.record(it) }?.takeIf { it.mergedInto == wire.syncId }
        if (winner != null) {
            // Two phones merged the same pair in opposite directions (line counts changed between the two decisions):
            // applying both would delete both copies. The smaller sync id survives on every phone, as in merge().
            if (wire.syncId < winner.syncId) return // this phone's tombstone follows the rule, the incoming one does not
            // The local tombstone is the one that breaks the rule: the survivor here is the expense that is now merged
            // away by the incoming tombstone. It takes the identity of the smaller id, and the next capture stamps it.
            val live = local.expenseId?.takeIf { !local.deleted }?.let { expenses.expense(it) } ?: return
            sync.putRecord(
                local.copy(
                    hlc = wire.hlc, expenseId = null, deleted = true, deletedAt = c.now, mergedInto = wire.mergedInto,
                    seq = c.cursor.nextSeq(), fromPeer = c.peerId, dirtyAt = null, held = false,
                ),
            )
            sync.putRecord(winner.copy(expenseId = live.id, deleted = false, deletedAt = null, mergedInto = null, fromPeer = null, dirtyAt = c.now, held = false))
            return
        }
        if (local.held) sync.deleteHeld(local.syncId)
        val live = local.expenseId?.takeIf { !local.deleted }?.let { expenses.expense(it) }
        if (live != null) {
            c.writer.delete(live)
            c.tally.deleted++
        }
        sync.putRecord(
            local.copy(
                hlc = wire.hlc, deleted = true, deletedAt = if (local.deleted) local.deletedAt ?: c.now else c.now, mergedInto = wire.mergedInto,
                seq = c.cursor.nextSeq(), fromPeer = c.peerId, dirtyAt = null, held = false,
            ),
        )
    }

    /** A newer live version of a known expense, or an edit that revives a deleted one. */
    private suspend fun update(c: Ctx, wire: WireExpense, local: SyncRecordEntity) {
        val old = local.expenseId?.takeIf { !local.deleted }?.let { expenses.expense(it) }
        if (old == null) {
            insertLive(c, wire, local, c.peerId)
            c.tally.added++
            return
        }
        val entity = wire.toEntity(resolveCategory(c, wire.category), old.receiptPath)
        c.writer.save(entity, wire.toLines(), wire.toSeeds(), old)
        sync.putRecord(local.copy(hlc = wire.hlc, mergedInto = null, seq = c.cursor.nextSeq(), fromPeer = c.peerId, dirtyAt = null))
        c.tally.updated++
    }

    /**
     * Inserts [wire] as a normal expense and stores its record, reusing [existing] (a held row, or the tombstone it
     * revives). The record keeps the sender's clock value: the expense is the same version everybody has.
     */
    private suspend fun insertLive(c: Ctx, wire: WireExpense, existing: SyncRecordEntity?, fromPeer: String?): ExpenseEntity {
        val entity = wire.toEntity(resolveCategory(c, wire.category), null)
        val id = c.writer.save(entity, wire.toLines(), wire.toSeeds(), null)
        val saved = checkNotNull(expenses.expense(id))
        val base = existing ?: SyncRecordEntity(wire.syncId, id, wire.hlc)
        sync.putRecord(
            base.copy(
                expenseId = id, hlc = wire.hlc, deleted = false, deletedAt = null, mergedInto = null, seq = c.cursor.nextSeq(),
                fromPeer = fromPeer, dirtyAt = null, held = false,
            ),
        )
        hintBankDraft(c, saved)
        return saved
    }

    /**
     * Offers the new expense to a waiting bank draft that looks like its payment ([BankMatcher.draftsFor]) by setting
     * the draft's match, which the "Link to existing" flow shows. Nothing is linked without the user.
     */
    private suspend fun hintBankDraft(c: Ctx, expense: ExpenseEntity) {
        val draft = BankMatcher.draftsFor(bank, expense).firstOrNull { it.matchExpenseId == null } ?: return
        bank.update(draft.copy(matchExpenseId = expense.id, updatedAt = c.now))
    }

    /**
     * The category of a received expense: the builtin key first, then the comparable name (case, accents and a plural
     * s ignored; active ones first, an archived match is used as it is, not brought back), else a new category with the
     * sender's icon and colour. The category lock is held by the caller.
     */
    private suspend fun resolveCategory(c: Ctx, wire: WireCategory?): Long? {
        if (wire == null) return null
        val all = expenses.categories()
        wire.key?.let { key -> all.firstOrNull { it.key == key }?.let { return it.id } }
        val wanted = CategoryMatcher.comparable(wire.name)
        if (wanted.isNotEmpty()) {
            val named = all.filter { CategoryMatcher.comparable(it.name) == wanted }
            (named.firstOrNull { !it.archived } ?: named.firstOrNull())?.let { return it.id }
        }
        val id = expenses.insertCategory(
            ExpenseCategoryEntity(
                name = wire.name.trim().ifEmpty { "?" }, iconKey = wire.iconKey, color = wire.color,
                sort = (all.maxOfOrNull { it.sort } ?: -1) + 1, builtin = false, key = null,
            ),
        )
        c.tally.categories++
        return id
    }

    /**
     * The local expenses [wire] may duplicate (with their sync ids), best first: closest date, then smallest id.
     * Expenses whose current version came from [fromPeer], the phone that sent [wire], are left out: that phone has
     * both of them live, so it already ruled on the pair (its dedup found nothing, or its user chose "keep both").
     * Without this, one "keep both" would raise the same question again on every other phone.
     */
    private suspend fun duplicatesOf(wire: WireExpense, fromPeer: String?): List<Pair<ExpenseEntity, String>> =
        expenses.expensesLike(wire.currency, wire.amountMinor, wire.dateDay - DuplicateRules.DAY_WINDOW, wire.dateDay + DuplicateRules.DAY_WINDOW)
            .filter { DuplicateRules.sameMerchant(wire.title, it.title) }
            .sortedWith(compareBy({ abs(it.dateDay - wire.dateDay) }, { it.id }))
            .mapNotNull { e ->
                sync.recordForExpense(e.id)?.takeIf { !it.deleted && it.syncId != wire.syncId && (fromPeer == null || it.fromPeer != fromPeer) }?.let { e to it.syncId }
            }

    /**
     * After the batch: a held expense whose match is gone (deleted, merged away, or edited into something else) is no
     * longer a duplicate and is inserted. One that resembles another expense now follows that one.
     */
    private suspend fun reevaluateHeld(c: Ctx) {
        for (row in sync.heldRows()) {
            val wire = SyncCodec.decodeExpense(row.payload)
            val record = sync.record(row.syncId)
            val matches = duplicatesOf(wire, record?.fromPeer)
            if (matches.isEmpty()) {
                sync.deleteHeld(row.syncId)
                insertLive(c, wire, record, record?.fromPeer)
                c.tally.added++
            } else if (matches.first().second != row.matchesSyncId) {
                sync.putHeld(row.copy(matchesSyncId = matches.first().second))
            }
        }
    }

    /**
     * Releases the held expenses that no longer resemble anything (their match was deleted or merged away on this phone).
     * Runs at the end of every session; a batch does it for itself.
     */
    suspend fun releaseResolved(): ApplyResult {
        if (sync.heldRows().isEmpty()) return ApplyResult()
        val tally = Tally()
        val (_, alerts) = repository.writeSynced { writer ->
            val c = Ctx(writer, LogCursor.load(sync), clock(), null, tally)
            reevaluateHeld(c)
            c.cursor.save()
        }
        return tally.result(alerts)
    }

    /** "Keep both": the held expense becomes a normal one. Returns the budget alerts it raised. */
    suspend fun keepBoth(syncId: String): ApplyResult {
        val tally = Tally()
        val (_, alerts) = repository.writeSynced { writer ->
            val c = Ctx(writer, LogCursor.load(sync), clock(), null, tally)
            release(c, syncId)
            c.cursor.save()
        }
        return tally.result(alerts)
    }

    private suspend fun release(c: Ctx, syncId: String) {
        val row = sync.held(syncId) ?: return
        val wire = SyncCodec.decodeExpense(row.payload)
        val record = sync.record(syncId)
        sync.deleteHeld(syncId)
        insertLive(c, wire, record, record?.fromPeer)
        c.tally.added++
    }

    /**
     * "Merge": keep one of the two and tombstone the other with `mergedInto`, so the decision reaches every phone and
     * the loser never comes back. The winner is the expense with more product lines. A tie goes to the smaller sync
     * id, not to the local one as the first design said: two phones that merge the same pair on their own must pick the
     * same winner, or each would delete the copy the other kept and nothing would be left.
     *
     * The loser's record is marked changed here, so the next `SyncLog.capture` stamps it with a new clock value, which
     * is what carries the merge to the other phones.
     */
    suspend fun merge(syncId: String): ApplyResult {
        val tally = Tally()
        val (_, alerts) = repository.writeSynced { writer ->
            val c = Ctx(writer, LogCursor.load(sync), clock(), null, tally)
            val row = sync.held(syncId)
            val record = sync.record(syncId)
            val matchRecord = row?.let { sync.record(it.matchesSyncId) }
            val match = matchRecord?.takeIf { !it.deleted }?.expenseId?.let { expenses.expense(it) }
            when {
                row == null || record == null -> Unit
                matchRecord == null || match == null -> release(c, syncId)
                else -> {
                    val wire = SyncCodec.decodeExpense(row.payload)
                    val localLines = expenses.receiptLines(match.id).size
                    val incomingWins = wire.lines.size > localLines || (wire.lines.size == localLines && syncId < matchRecord.syncId)
                    sync.deleteHeld(syncId)
                    if (incomingWins) {
                        insertLive(c, wire, record, record.fromPeer)
                        c.writer.delete(match)
                        sync.putRecord(matchRecord.copy(deleted = true, deletedAt = c.now, mergedInto = syncId, dirtyAt = c.now, held = false))
                        c.tally.added++
                        c.tally.deleted++
                    } else {
                        sync.putRecord(record.copy(expenseId = null, held = false, deleted = true, deletedAt = c.now, mergedInto = matchRecord.syncId, dirtyAt = c.now))
                    }
                }
            }
            reevaluateHeld(c)
            c.cursor.save()
        }
        return tally.result(alerts)
    }
}
