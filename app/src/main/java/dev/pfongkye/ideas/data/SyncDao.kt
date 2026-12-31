package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** Access to the sync tables. The rules (stamping, retention, guard) are in `SyncLog`. */
@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_record WHERE sync_id = :syncId")
    suspend fun record(syncId: String): SyncRecordEntity?

    @Query("SELECT * FROM sync_record WHERE expense_id = :expenseId")
    suspend fun recordForExpense(expenseId: Long): SyncRecordEntity?

    @Query("SELECT * FROM sync_record ORDER BY sync_id")
    suspend fun records(): List<SyncRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRecord(record: SyncRecordEntity)

    @Update
    suspend fun updateRecord(record: SyncRecordEntity)

    /** Records changed here and not stamped yet, oldest edit first. */
    @Query("SELECT * FROM sync_record WHERE dirty_at IS NOT NULL ORDER BY dirty_at, sync_id")
    suspend fun dirtyRecords(): List<SyncRecordEntity>

    /**
     * Stamped records after [seq] that did not come from [excludePeer], in log order. Held ones are not shared. Records
     * from [excludePeer] up to [resetSeq] are included: they were received before its current epoch began.
     */
    @Query(
        "SELECT * FROM sync_record WHERE seq > :seq AND held = 0 AND (from_peer IS NULL OR from_peer != :excludePeer OR seq <= :resetSeq) " +
            "ORDER BY seq LIMIT :limit",
    )
    suspend fun recordsAfter(seq: Long, excludePeer: String, resetSeq: Long, limit: Int): List<SyncRecordEntity>

    /** Drops tombstones deleted before [before] (ms) that nothing waits to stamp. Returns how many. */
    @Query("DELETE FROM sync_record WHERE deleted = 1 AND held = 0 AND dirty_at IS NULL AND deleted_at < :before")
    suspend fun purgeTombstones(before: Long): Int

    @Query("SELECT * FROM sync_meta WHERE id = 1")
    suspend fun meta(): SyncMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putMeta(meta: SyncMetaEntity)

    @Query("UPDATE sync_guard SET `on` = :on WHERE id = 1")
    suspend fun setGuard(on: Int)

    @Query("SELECT `on` FROM sync_guard WHERE id = 1")
    suspend fun guard(): Int?

    @Query("SELECT * FROM sync_peer ORDER BY name, device_id")
    suspend fun peers(): List<SyncPeerEntity>

    @Query("SELECT * FROM sync_peer WHERE device_id = :deviceId")
    suspend fun peer(deviceId: String): SyncPeerEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putPeer(peer: SyncPeerEntity)

    @Query("SELECT * FROM sync_held ORDER BY received_at, sync_id")
    suspend fun heldRows(): List<SyncHeldEntity>

    @Query("SELECT * FROM sync_held WHERE sync_id = :syncId")
    suspend fun held(syncId: String): SyncHeldEntity?

    /**
     * The held expenses, oldest first. The join only makes Room re-run the query when the local expense a held one
     * resembles changes, so the review list stays current.
     */
    @Query(
        "SELECT h.* FROM sync_held h LEFT JOIN sync_record r ON r.sync_id = h.matches_sync_id " +
            "LEFT JOIN expense e ON e.id = r.expense_id ORDER BY h.received_at, h.sync_id",
    )
    fun observeHeld(): Flow<List<SyncHeldEntity>>

    @Query("SELECT COUNT(*) FROM sync_held")
    fun observeHeldCount(): Flow<Int>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putHeld(held: SyncHeldEntity)

    @Query("DELETE FROM sync_held WHERE sync_id = :syncId")
    suspend fun deleteHeld(syncId: String)

    @Query("DELETE FROM sync_record")
    suspend fun clearRecords()

    @Query("DELETE FROM sync_held")
    suspend fun clearHeld()

    @Query("DELETE FROM sync_peer")
    suspend fun clearPeers()

    /** The records of held expenses (no local expense behind them), for leaving a household. */
    @Query("DELETE FROM sync_record WHERE held = 1")
    suspend fun clearHeldRecords()
}
