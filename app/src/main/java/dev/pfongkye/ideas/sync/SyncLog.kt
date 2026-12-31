package dev.pfongkye.ideas.sync

import androidx.room.RoomDatabase
import androidx.room.withTransaction
import dev.pfongkye.ideas.data.ExpenseDao
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ReceiptLineEntity
import dev.pfongkye.ideas.data.SyncDao
import dev.pfongkye.ideas.data.SyncMetaEntity
import dev.pfongkye.ideas.data.SyncPeerEntity
import dev.pfongkye.ideas.data.SyncRecordEntity
import java.util.UUID

/** A record of the log with what it describes. A tombstone has no [expense]. */
data class SyncChange(
    val record: SyncRecordEntity,
    val expense: ExpenseEntity?,
    val lines: List<ReceiptLineEntity>,
    val category: ExpenseCategoryEntity?,
)

/**
 * The local log of changes: turns the "changed here" marks left by the triggers into stamped, numbered records, and
 * serves them to other phones.
 *
 * Every method that writes runs in one Room transaction, so an interrupted run leaves nothing half done.
 */
class SyncLog(
    private val database: RoomDatabase,
    private val dao: SyncDao,
    private val expenses: ExpenseDao,
) {
    /**
     * Stamps every record changed locally: a new clock value from [Hlc.tick] and the next log number, then clears
     * `dirty_at`. Call it at the start of a session and before anything is read to be sent.
     *
     * The new clock is above the previous version of the record, above the last value this phone issued and at least
     * the time of the edit (`dirty_at`), so an edit made after seeing a version never loses to it even when the phone's
     * clock is behind, and an edit keeps the time it was made rather than the time of the sync. A record that was
     * stamped and was edited again gets a new value and a new number.
     *
     * It also purges tombstones deleted more than [RETENTION_MS] ago. A phone that stays away longer than that can
     * bring deleted expenses back (documented limit).
     *
     * When `sync_meta.device_id` is not [deviceId], or [resetEpoch] is true (the database was restored from a backup),
     * a new epoch starts, so peers ask for this phone's log from the beginning.
     *
     * @return how many records were stamped
     */
    suspend fun capture(deviceId: String, now: Long = System.currentTimeMillis(), resetEpoch: Boolean = false): Int =
        database.withTransaction {
            var meta = dao.meta() ?: SyncMetaEntity(1, newEpoch(), deviceId, 0, 0, 0)
            if (resetEpoch || meta.deviceId != deviceId) meta = meta.copy(epoch = newEpoch(), deviceId = deviceId)
            dao.purgeTombstones(now - RETENTION_MS)
            var issued = Hlc(meta.hlcWall, meta.hlcCounter, deviceId)
            var seq = meta.seq
            val dirty = dao.dirtyRecords()
            for (record in dirty) {
                val edit = Hlc(record.dirtyAt ?: now, 0, deviceId)
                val base = listOfNotNull(Hlc.decode(record.hlc), issued, edit).max()
                val next = base.tick(record.dirtyAt ?: now, deviceId)
                issued = next
                dao.updateRecord(record.copy(hlc = next.encode(), seq = ++seq, dirtyAt = null, fromPeer = null))
            }
            dao.putMeta(meta.copy(seq = seq, hlcWall = issued.wall, hlcCounter = issued.counter))
            dirty.size
        }

    /**
     * Stamped changes after [seq], in log order, for the phone [excludePeer] (it is not sent what came from it, except
     * what we held when its current epoch began, see [SyncPeerEntity.resetSeq]). At most [limit] records. Held records
     * are not shared.
     */
    suspend fun changesAfter(seq: Long, excludePeer: String, limit: Int): List<SyncChange> =
        dao.recordsAfter(seq, excludePeer, dao.peer(excludePeer)?.resetSeq ?: 0, limit).let { records ->
            val categories = expenses.categories().associateBy { it.id }
            records.map { record ->
            val expense = if (record.deleted) null else record.expenseId?.let { expenses.expense(it) }
            val lines = expense?.let { expenses.receiptLines(it.id) }.orEmpty()
            SyncChange(record, expense, lines, expense?.categoryId?.let { categories[it] })
            }
        }

    /**
     * Runs [block] with `sync_guard.on = 1` inside a transaction, so the triggers ignore what the block writes. The
     * guard is set back to 0 in every case, before the transaction ends.
     */
    suspend fun <T> withGuard(block: suspend () -> T): T = database.withTransaction {
        dao.setGuard(1)
        try {
            block()
        } finally {
            dao.setGuard(0)
        }
    }

    /**
     * Forgets everything about syncing: records, held expenses and peers. The log restarts empty with a new epoch. The
     * singleton rows (`sync_guard`, `sync_meta`) stay, because the triggers need the guard row. Used by "delete all
     * data" and when leaving a household with a wipe.
     */
    suspend fun clearAll() {
        database.withTransaction {
            dao.clearRecords()
            dao.clearHeld()
            dao.clearPeers()
            val meta = dao.meta()
            dao.putMeta(SyncMetaEntity(1, newEpoch(), meta?.deviceId.orEmpty(), 0, meta?.hlcWall ?: 0, meta?.hlcCounter ?: 0))
            dao.setGuard(0)
        }
    }

    /**
     * Leaving a household: forgets the peers and the held expenses (with their records, so that joining again offers
     * them once more). The other records stay, so joining a household again does not duplicate the expenses.
     */
    suspend fun leave() {
        database.withTransaction {
            dao.clearHeld()
            dao.clearHeldRecords()
            dao.clearPeers()
        }
    }

    /** The key changed: the cursors and the device list belong to the old household, so they are dropped. Idempotent. */
    suspend fun forgetPeers() = dao.clearPeers()

    companion object {
        /** Tombstones are kept this long (180 days). */
        const val RETENTION_MS = 180L * 24 * 60 * 60 * 1000

        private fun newEpoch(): String = UUID.randomUUID().toString()
    }
}
