package dev.pfongkye.ideas.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptQuantity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The triggers on real SQLite: every write path of the app must leave a dirty `sync_record`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncTriggersTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private lateinit var log: SyncLog

    @Before
    fun setUp() {
        db = SyncTestDatabase.create(ApplicationProvider.getApplicationContext<Context>())
        log = SyncLog(db, db.syncDao(), db.expenseDao())
        repo = ExpenseRepository(db.expenseDao(), null, log) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun records() = db.syncDao().records()

    /** Stamps and clears the dirty marks, so the next test step sees only its own change. */
    private suspend fun settle() = log.capture("me", now = 5_000)

    @Test
    fun theTriggersAndTheSingletonRowsExistOnAFreshDatabase() = runBlocking {
        val names = mutableListOf<String>()
        db.openHelper.writableDatabase.query("SELECT name FROM sqlite_master WHERE type = 'trigger'").use { while (it.moveToNext()) names += it.getString(0) }
        assertEquals(SyncTriggers.STATEMENTS.size, names.size)
        assertEquals(0, db.syncDao().guard())
        assertNotNull(db.syncDao().meta())
    }

    @Test
    fun installingAgainIsHarmless() {
        SyncTriggers.install(db.openHelper.writableDatabase)
        SyncTriggers.seed(db.openHelper.writableDatabase)
    }

    @Test
    fun insertCreatesADirtyRecordWithAUuid() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        val r = records().single()
        assertEquals(id, r.expenseId)
        assertTrue(Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(r.syncId))
        assertNotNull(r.dirtyAt)
        assertFalse(r.deleted)
        assertEquals("", r.hlc)
        assertEquals(0L, r.seq)
    }

    @Test
    fun updateMarksTheRecordDirtyAgainWithTheSameId() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        val syncId = records().single().syncId
        settle()
        assertNull(records().single().dirtyAt)
        db.expenseDao().updateExpense(db.expenseDao().expense(id)!!.copy(title = "Lidl"))
        val r = records().single()
        assertEquals(syncId, r.syncId)
        assertNotNull(r.dirtyAt)
    }

    @Test
    fun aLineChangeMarksTheRecordDirtyWithoutTouchingDeleted() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        settle()
        db.expenseDao().insertReceiptLines(listOf(SyncTestDatabase.line(id)))
        assertNotNull(records().single().dirtyAt)
        settle()
        val line = db.expenseDao().receiptLines(id).single()
        db.openHelper.writableDatabase.execSQL("UPDATE receipt_line SET name = 'Bread' WHERE id = ${line.id}")
        assertNotNull(records().single().dirtyAt)
        settle()
        db.expenseDao().deleteReceiptLines(id)
        val r = records().single()
        assertNotNull(r.dirtyAt)
        assertFalse(r.deleted)
    }

    @Test
    fun deleteMakesATombstone() = runBlocking {
        val e = SyncTestDatabase.expense()
        val id = repo.saveWithId(e).first
        settle()
        repo.delete(db.expenseDao().expense(id)!!)
        val r = records().single()
        assertTrue(r.deleted)
        assertNotNull(r.deletedAt)
        assertNotNull(r.dirtyAt)
        assertEquals(id, r.expenseId)
    }

    @Test
    fun deletingAnExpenseWithLinesAlsoLeavesATombstone() = runBlocking {
        val line = ReceiptLine("Milk", ReceiptQuantity(1000), 100, 100)
        val id = repo.saveWithId(SyncTestDatabase.expense(), listOf(line)).first
        settle()
        repo.delete(db.expenseDao().expense(id)!!)
        assertEquals(0, db.expenseDao().receiptLines(id).size)
        // The cascade deleted the lines and fired the line trigger: it must not have undone the tombstone.
        assertTrue(records().single().deleted)
    }

    @Test
    fun upsertOfAnExistingIdKeepsTheSyncIdAndTheLines() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense(), listOf(ReceiptLine("Milk", ReceiptQuantity(1000), 100, 100))).first
        val syncId = records().single().syncId
        settle()
        // upsertExpense is INSERT OR REPLACE: the old row goes without a delete trigger.
        db.expenseDao().upsertExpense(db.expenseDao().expense(id)!!.copy(title = "Edited"))
        val r = records().single()
        assertEquals(syncId, r.syncId)
        assertFalse(r.deleted)
        assertNull(r.deletedAt)
        assertNotNull(r.dirtyAt)
        assertEquals(1, records().size)
    }

    @Test
    fun saveOfAnEditedExpenseKeepsItsIdentityThroughTheRepository() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        val syncId = records().single().syncId
        repo.save(db.expenseDao().expense(id)!!.copy(title = "New title"))
        assertEquals(syncId, records().single().syncId)
    }

    @Test
    fun undoRestoreWithTheSameIdRevivesTheSameSyncId() = runBlocking {
        val line = ReceiptLine("Milk", ReceiptQuantity(1000), 100, 100)
        val id = repo.saveWithId(SyncTestDatabase.expense(), listOf(line)).first
        val syncId = records().single().syncId
        val expense = db.expenseDao().expense(id)!!
        settle()
        val lines = repo.delete(expense)
        settle()
        assertTrue(records().single().deleted)
        repo.restore(expense, lines)
        val r = records().single()
        assertEquals(syncId, r.syncId)
        assertFalse(r.deleted)
        assertNull(r.deletedAt)
        assertNotNull(r.dirtyAt)
    }

    @Test
    fun setCategoryMarksEveryTouchedExpenseDirty() = runBlocking {
        repo.ensureSeeded()
        val a = repo.saveWithId(SyncTestDatabase.expense("A")).first
        val b = repo.saveWithId(SyncTestDatabase.expense("B")).first
        settle()
        val cat = db.expenseDao().categories().first().id
        repo.applyCategory(listOf(a, b), cat, "a")
        assertEquals(listOf(true, true), records().map { it.dirtyAt != null })
    }

    @Test
    fun aBankImportOfAnExpenseIsCaptured() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense("Bank").copy(source = ExpenseSource.BANK)).first
        assertEquals(id, records().single().expenseId)
    }

    @Test
    fun theGuardSilencesEveryTrigger() = runBlocking {
        val id = repo.saveWithId(SyncTestDatabase.expense()).first
        settle()
        val before = records()
        log.withGuard {
            val dao = db.expenseDao()
            dao.updateExpense(dao.expense(id)!!.copy(title = "Remote"))
            dao.insertReceiptLines(listOf(SyncTestDatabase.line(id)))
            val other = dao.upsertExpense(SyncTestDatabase.expense("Remote only"))
            assertTrue(other > 0)
            dao.deleteExpense(dao.expense(id)!!)
        }
        assertEquals(before, records())
        assertEquals(0, db.syncDao().guard())
    }

    @Test
    fun theGuardIsResetWhenTheBlockFails() = runBlocking {
        try {
            log.withGuard { error("boom") }
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, db.syncDao().guard())
        repo.saveWithId(SyncTestDatabase.expense())
        assertEquals(1, records().size)
    }

    @Test
    fun twoExpensesGetTwoDifferentIds() = runBlocking {
        repo.saveWithId(SyncTestDatabase.expense("A"))
        repo.saveWithId(SyncTestDatabase.expense("B"))
        val ids = records().map { it.syncId }
        assertEquals(2, ids.distinct().size)
        assertNotEquals(ids[0], ids[1])
    }
}
