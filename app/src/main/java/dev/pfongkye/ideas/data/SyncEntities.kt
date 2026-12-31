package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * The global identity and the sync state of one expense. It is a side table so that [ExpenseEntity] and every
 * query on it stay as they are: SQLite triggers (see `SyncTriggers`) fill it for every write path.
 *
 * - [syncId] is a random UUID, the id of the expense on every phone of the household.
 * - [expenseId] is the local row id. Expense ids are AUTOINCREMENT, so an id is never given to another expense.
 *   Unique, and no foreign key on purpose: a tombstone must outlive its expense row. Null when there is no local row
 *   (a held expense waits in `sync_held`).
 * - [hlc] is the version of the expense (see `Hlc`), empty while it was never stamped.
 * - [deleted] and [deletedAt] make a tombstone: the row is kept so that the deletion can reach the other phones, and
 *   [deletedAt] (ms) lets it be purged after the retention period. [mergedInto] is the [syncId] that replaced this
 *   expense after a duplicate merge; such a tombstone is final.
 * - [seq] is the position in this phone's log: every stamped change gets the next number, which is what the other
 *   phones ask for ("everything after seq N"). 0 means never stamped.
 * - [fromPeer] is the device the current version came from, null for a local edit. A phone is never sent back what it
 *   gave us.
 * - [dirtyAt] (ms), when not null, says "changed here since the last stamp".
 * - [held] is 1 for a received expense that looks like an existing one and waits for review instead of being inserted.
 */
@Entity(
    tableName = "sync_record",
    indices = [Index(value = ["expense_id"], unique = true), Index("seq"), Index("dirty_at")],
)
data class SyncRecordEntity(
    @PrimaryKey @ColumnInfo(name = "sync_id") val syncId: String,
    @ColumnInfo(name = "expense_id") val expenseId: Long?,
    val hlc: String,
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    @ColumnInfo(name = "merged_into") val mergedInto: String? = null,
    @ColumnInfo(defaultValue = "0") val seq: Long = 0,
    @ColumnInfo(name = "from_peer") val fromPeer: String? = null,
    @ColumnInfo(name = "dirty_at") val dirtyAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val held: Boolean = false,
)

/**
 * A received expense kept out of the `expense` table because it looks like one already there. [payload] is the wire
 * JSON as received, [matchesSyncId] the local expense it resembles, [receivedAt] (ms) orders the review list.
 */
@Entity(tableName = "sync_held")
data class SyncHeldEntity(
    @PrimaryKey @ColumnInfo(name = "sync_id") val syncId: String,
    @ColumnInfo(name = "matches_sync_id") val matchesSyncId: String,
    val payload: String,
    @ColumnInfo(name = "received_at") val receivedAt: Long,
)

/**
 * A phone of the household this phone has met. [pulledSeq] is the highest log position of that phone, in its [epoch],
 * that was already applied here: the next session asks for what comes after it, so an interrupted session resumes
 * where it stopped. [lastSeen] and [lastSync] are ms, shown in the UI. [resetSeq] is this phone's log number when that
 * phone started a new epoch (restore, delete all, or first met): what we hold from it up to there is sent back to it,
 * because it may have lost it. Later records from it are not.
 */
@Entity(tableName = "sync_peer")
data class SyncPeerEntity(
    @PrimaryKey @ColumnInfo(name = "device_id") val deviceId: String,
    val epoch: String,
    val name: String,
    @ColumnInfo(name = "last_seen") val lastSeen: Long,
    @ColumnInfo(name = "last_sync") val lastSync: Long,
    @ColumnInfo(name = "pulled_seq") val pulledSeq: Long,
    @ColumnInfo(name = "reset_seq", defaultValue = "0") val resetSeq: Long = 0,
)

/**
 * The single row (id 1) of this phone's log state. [epoch] names the current numbering of [seq]: it changes when the
 * database was restored from a backup or moved to another device, so peers start again from 0. [deviceId] is the
 * device id the epoch belongs to. [hlcWall] and [hlcCounter] are the last clock value issued, so the clock never goes
 * back even when the phone's time does.
 */
@Entity(tableName = "sync_meta")
data class SyncMetaEntity(
    @PrimaryKey val id: Int = 1,
    val epoch: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    val seq: Long,
    @ColumnInfo(name = "hlc_wall") val hlcWall: Long,
    @ColumnInfo(name = "hlc_counter") val hlcCounter: Int,
)

/**
 * The single row (id 1) the triggers read. [on] is 1 while the sync engine applies remote data, so that its writes are
 * not taken for local edits. It is reset inside the same transaction, so it is never 1 once the transaction ended.
 */
@Entity(tableName = "sync_guard")
data class SyncGuardEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "on") val on: Int,
)
