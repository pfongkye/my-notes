package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptAnalysisSchedulerTest {
    private val release = CompletableDeferred<Unit>()
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var work: WorkManager
    private lateinit var scheduler: ReceiptAnalysisScheduler

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // The real worker needs the app container: this one stays running until the test releases it.
        val factory = object : WorkerFactory() {
            override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                object : CoroutineWorker(appContext, workerParameters) {
                    override suspend fun doWork(): Result {
                        release.await()
                        return Result.success()
                    }
                }
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(factory).build())
        work = WorkManager.getInstance(context)
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        scheduler = ReceiptAnalysisScheduler(context, ExpenseRepository(db.expenseDao(), null) { "EUR" })
    }

    @After
    fun tearDown() = db.close()

    private fun infos(expenseId: Long) = work.getWorkInfosForUniqueWork(ReceiptAnalysisScheduler.rereadName(expenseId)).get()

    @Test
    fun rereadIsExpeditedWorkOfItsOwnAndOnlyOnePerExpense() {
        scheduler.enqueueReread(7)
        scheduler.enqueueReread(7)
        scheduler.enqueueReread(8)
        assertEquals(1, infos(7).size)
        assertEquals(1, infos(8).size)
        assertTrue(ReceiptAnalysisScheduler.TAG in infos(7).single().tags)
    }

    @Test
    fun rereadingIsTrueWhileTheWorkIsQueued() = runBlocking {
        assertFalse(scheduler.rereading(7).first())
        scheduler.enqueueReread(7)
        assertTrue(scheduler.rereading(7).first())
        assertFalse(scheduler.rereading(8).first())
        release.complete(Unit)
        Unit
    }
}
