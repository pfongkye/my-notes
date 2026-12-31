package dev.pfongkye.ideas.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.sync.SyncLog
import dev.pfongkye.ideas.sync.SyncTestDatabase
import dev.pfongkye.ideas.sync.SyncTriggers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A backup is a `VACUUM INTO` copy of the database: the sync tables and the triggers must come along. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncBackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun open(file: File, withCallback: Boolean): IdeasDatabase {
        val b = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path).allowMainThreadQueries()
        if (withCallback) b.addCallback(SyncTriggers.callback)
        return b.build()
    }

    private fun triggerCount(db: IdeasDatabase): Int =
        db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger'").use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun aSnapshotKeepsTheSyncRecordsTheMetaAndTheTriggers() = runBlocking {
        val live = File(tmp.newFolder("live"), "ideas.db")
        val db = open(live, withCallback = true)
        val log = SyncLog(db, db.syncDao(), db.expenseDao())
        val repo = ExpenseRepository(db.expenseDao(), null, log) { "EUR" }
        repo.saveWithId(SyncTestDatabase.expense("A"))
        repo.saveWithId(SyncTestDatabase.expense("B"))
        log.capture("me", now = 1000)
        val before = db.syncDao().records()
        val meta = db.syncDao().meta()

        val snapshot = File(tmp.newFolder("snap"), "ideas.db")
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.create(live, snapshot))
        db.close()

        // Opened like the app does after a restore, but even without the callback the triggers are in the file.
        val restored = open(snapshot, withCallback = false)
        try {
            assertEquals(before, restored.syncDao().records())
            assertEquals(meta, restored.syncDao().meta())
            assertEquals(SyncTriggers.STATEMENTS.size, triggerCount(restored))
            val restoredRepo = ExpenseRepository(restored.expenseDao(), null) { "EUR" }
            restoredRepo.saveWithId(SyncTestDatabase.expense("C"))
            assertEquals(3, restored.syncDao().records().size)
            assertTrue(restored.syncDao().records().any { it.dirtyAt != null })
        } finally {
            restored.close()
        }
    }

    @Test
    fun aRestoredDatabaseWithoutTriggersGetsThemOnOpen() = runBlocking {
        val file = File(tmp.newFolder("lost"), "ideas.db")
        val db = open(file, withCallback = true)
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER sync_expense_insert")
        db.close()
        val reopened = open(file, withCallback = true)
        try {
            assertEquals(SyncTriggers.STATEMENTS.size, triggerCount(reopened))
        } finally {
            reopened.close()
        }
    }
}
