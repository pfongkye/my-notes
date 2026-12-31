package dev.pfongkye.ideas.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SyncPeerEntity
import dev.pfongkye.ideas.data.SyncHeldEntity
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptQuantity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncLogTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private lateinit var log: SyncLog
    private val day = 24L * 60 * 60 * 1000

    @Before
    fun setUp() {
        db = SyncTestDatabase.create(ApplicationProvider.getApplicationContext<Context>())
        log = SyncLog(db, db.syncDao(), db.expenseDao())
        repo = ExpenseRepository(db.expenseDao(), null, log) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun records() = db.syncDao().records()

    private fun setDirtyAt(ms: Long) = db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET dirty_at = $ms WHERE dirty_at IS NOT NULL")

    @Test
    fun captureStampsDirtyRecordsInEditOrderAndNumbersThem() = runBlocking {
        val a = repo.saveWithId(SyncTestDatabase.expense("A")).first
        val b = repo.saveWithId(SyncTestDatabase.expense("B")).first
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET dirty_at = 2000 WHERE expense_id = $a")
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET dirty_at = 1000 WHERE expense_id = $b")
        assertEquals(2, log.capture("me", now = 9_000))
        val byExpense = records().associateBy { it.expenseId }
        assertEquals(2L, byExpense.getValue(a).seq)
        assertEquals(1L, byExpense.getValue(b).seq)
        assertTrue(byExpense.getValue(a).hlc > byExpense.getValue(b).hlc)
        assertTrue(records().all { it.dirtyAt == null && it.hlc.endsWith("-me") })
        // The wall is the time of the edit, not of the capture.
        assertEquals(2000L, Hlc.decode(byExpense.getValue(a).hlc)!!.wall)
        assertEquals(0, log.capture("me", now = 9_500))
        assertEquals(2L, db.syncDao().meta()!!.seq)
    }

    @Test
    fun anEditedRecordGetsANewHlcAndSeq() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        setDirtyAt(1000)
        log.capture("me", now = 5000)
        val first = records().single()
        repo.save(db.expenseDao().expense(id)!!.copy(title = "Edit"))
        setDirtyAt(2000)
        log.capture("me", now = 5000)
        val second = records().single()
        assertEquals(first.syncId, second.syncId)
        assertTrue(second.hlc > first.hlc)
        assertEquals(first.seq + 1, second.seq)
    }

    @Test
    fun aSlowClockStillOrdersAfterThePreviousVersion() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        // The previous version came from another phone whose clock is ahead.
        val ahead = Hlc(10_000, 4, "zzz-other").encode()
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET hlc = '$ahead', seq = 1, from_peer = 'zzz-other', dirty_at = NULL")
        repo.save(db.expenseDao().expense(id)!!.copy(title = "Mine"))
        setDirtyAt(1_000)
        log.capture("me", now = 1_000)
        val r = records().single()
        assertTrue(r.hlc > ahead)
        assertNull(r.fromPeer)
        assertEquals(Hlc(10_000, 5, "me").encode(), r.hlc)
    }

    @Test
    fun theClockNeverGoesBackAcrossRecords() = runBlocking {
        repo.saveWithId(SyncTestDatabase.expense("A"))
        setDirtyAt(9_000)
        log.capture("me", now = 9_000)
        repo.saveWithId(SyncTestDatabase.expense("B"))
        setDirtyAt(100) // the phone clock was set back
        log.capture("me", now = 100)
        val sorted = records().sortedBy { it.seq }
        assertTrue(sorted[1].hlc > sorted[0].hlc)
    }

    @Test
    fun tombstonesArePurgedAfter180DaysButNotAt179() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        repo.delete(db.expenseDao().expense(id)!!)
        val deletedAt = 1_000_000L
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET deleted_at = $deletedAt")
        log.capture("me", now = deletedAt)
        assertEquals(1, records().size)
        log.capture("me", now = deletedAt + 179 * day)
        assertEquals(1, records().size)
        log.capture("me", now = deletedAt + 180 * day + 1)
        assertEquals(0, records().size)
    }

    @Test
    fun aLiveRecordAndAHeldOneAreNeverPurged() = runBlocking {
        repo.saveWithId(SyncTestDatabase.expense())
        log.capture("me", now = 1_000)
        log.capture("me", now = 1_000 + 400 * day)
        assertEquals(1, records().size)
    }

    @Test
    fun theEpochChangesWithTheDeviceIdAndOnReset() = runBlocking {
        log.capture("me", now = 1)
        val first = db.syncDao().meta()!!
        assertEquals("me", first.deviceId)
        log.capture("me", now = 2)
        assertEquals(first.epoch, db.syncDao().meta()!!.epoch)
        log.capture("other-phone", now = 3)
        val second = db.syncDao().meta()!!
        assertNotEquals(first.epoch, second.epoch)
        assertEquals("other-phone", second.deviceId)
        log.capture("other-phone", now = 4, resetEpoch = true)
        assertNotEquals(second.epoch, db.syncDao().meta()!!.epoch)
        // The log counter continues, so ordering inside this database stays valid.
        assertEquals(second.seq, db.syncDao().meta()!!.seq)
    }

    @Test
    fun changesAfterReturnsStampedRecordsInOrderWithTheirDataAndSkipsThePeer() = runBlocking {
        repo.ensureSeeded()
        val cat = db.expenseDao().categories().first()
        val a = repo.saveWithId(SyncTestDatabase.expense("A").copy(categoryId = cat.id), listOf(ReceiptLine("Milk", ReceiptQuantity(1000), 100, 100))).first
        val b = repo.saveWithId(SyncTestDatabase.expense("B")).first
        val c = repo.saveWithId(SyncTestDatabase.expense("C")).first
        repo.delete(db.expenseDao().expense(c)!!)
        log.capture("me", now = 5000)
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET from_peer = 'p1' WHERE expense_id = $b")
        val all = log.changesAfter(0, "p2", 50)
        assertEquals(3, all.size)
        assertEquals(all.map { it.record.seq }.sorted(), all.map { it.record.seq })
        val first = all.first { it.record.expenseId == a }
        assertEquals("A", first.expense!!.title)
        assertEquals(1, first.lines.size)
        assertEquals(cat.id, first.category!!.id)
        assertNull(all.first { it.record.expenseId == c }.expense)
        assertEquals(listOf(a, c), log.changesAfter(0, "p1", 50).map { it.record.expenseId }.sortedBy { it })
        assertEquals(1, log.changesAfter(0, "p2", 1).size)
        assertEquals(0, log.changesAfter(3, "p2", 50).size)
    }

    @Test
    fun heldRecordsAreNotShared() = runBlocking {
        repo.saveWithId(SyncTestDatabase.expense())
        log.capture("me", now = 5000)
        db.openHelper.writableDatabase.execSQL("UPDATE sync_record SET held = 1")
        assertEquals(0, log.changesAfter(0, "p", 50).size)
    }

    @Test
    fun deleteAllCreatesNoTombstoneAndClearsTheSyncTables() = runBlocking {
        repo.ensureSeeded()
        repo.saveWithId(SyncTestDatabase.expense("A"), listOf(ReceiptLine("Milk", ReceiptQuantity(1000), 100, 100)))
        repo.saveWithId(SyncTestDatabase.expense("B"))
        log.capture("me", now = 5000)
        db.syncDao().putPeer(SyncPeerEntity("p1", "e", "Phone", 1, 1, 7))
        db.syncDao().putHeld(SyncHeldEntity("h", "x", "{}", 1))
        val epoch = db.syncDao().meta()!!.epoch

        repo.deleteAll()

        assertEquals(0, db.expenseDao().expenseCount())
        assertEquals(0, records().size)
        assertEquals(0, db.syncDao().peers().size)
        assertEquals(0, db.syncDao().heldRows().size)
        val meta = db.syncDao().meta()!!
        assertEquals(0L, meta.seq)
        assertNotEquals(epoch, meta.epoch)
        assertEquals(0, db.syncDao().guard())
        // The triggers still work afterwards.
        repo.saveWithId(SyncTestDatabase.expense("After"))
        assertEquals(1, records().size)
    }
}
