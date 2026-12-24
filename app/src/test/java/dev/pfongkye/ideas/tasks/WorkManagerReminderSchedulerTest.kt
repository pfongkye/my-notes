package dev.pfongkye.ideas.tasks

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pfongkye.ideas.data.CaptureEntity
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WorkManagerReminderSchedulerTest {
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var work: WorkManager
    private lateinit var scheduler: WorkManagerReminderScheduler
    private val now = 1_800_000_000_000L
    private var zone: ZoneId = ZoneId.of("UTC")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context, Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        work = WorkManager.getInstance(context)
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        scheduler = WorkManagerReminderScheduler(context, db.cardDao(), { zone }, { now })
    }

    @After
    fun tearDown() = db.close()

    private fun task(id: String, dueAt: Long?) = CardTaskEntity(id, "card", "Task $id", false, dueAt, true, 0, 1)

    private fun infos(taskId: String) = work.getWorkInfosForUniqueWork(WorkManagerReminderScheduler.workName(taskId)).get()

    private fun active(taskId: String) = infos(taskId).filter { !it.state.isFinished }

    @Test
    fun schedule_createsUniqueWorkNamedAfterTheTask() {
        scheduler.schedule(task("a", now + 60_000), now + 60_000)
        assertEquals("task-reminder-a", WorkManagerReminderScheduler.workName("a"))
        assertEquals(WorkInfo.State.ENQUEUED, active("a").single().state)
    }

    @Test
    fun schedule_usesTheDelayUntilTheReminder() {
        scheduler.schedule(task("a", now + 90_000), now + 60_000)
        assertEquals(60_000L, active("a").single().initialDelayMillis)
    }

    @Test
    fun scheduledWork_carriesTheTaskAndTheDueDate_soTheWorkerPostsWhenItFires() = runBlocking {
        val dao = db.cardDao()
        db.captureDao().insertCapture(CaptureEntity("cap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        dao.insertDraftAsCard(CardEntity("card", "Trip", "S", "B", CardStatus.KEPT, 1, 1, "", "v2"), "cap", emptyList(), emptyList())
        val dueAt = now + 90_000
        val entity = CardTaskEntity("a", "card", "Call", false, dueAt, true, 0, 1)
        dao.insertTask(entity)
        TaskReminderWorker.daoProvider = { dao }
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        scheduler.schedule(entity, dueAt)
        val id = active("a").single().id
        WorkManagerTestInitHelper.getTestDriver(context)!!.setInitialDelayMet(id)
        // A CoroutineWorker runs on its own dispatcher: wait for it to finish.
        val deadline = System.currentTimeMillis() + 10_000
        while (infos("a").first { it.id == id }.state != WorkInfo.State.SUCCEEDED && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertEquals(WorkInfo.State.SUCCEEDED, infos("a").first { it.id == id }.state)
        val manager = context.getSystemService(NotificationManager::class.java)
        assertEquals(1, shadowOf(manager).allNotifications.size)
    }

    @Test
    fun reschedule_replacesThePreviousWork() {
        scheduler.schedule(task("a", now + 60_000), now + 60_000)
        val first = active("a").single().id
        scheduler.schedule(task("a", now + 120_000), now + 120_000)
        val second = active("a").single()
        assertTrue(first != second.id)
        assertEquals(120_000L, second.initialDelayMillis)
        // REPLACE cancels the old request, which no longer counts as pending work of the name.
        assertTrue(infos("a").none { it.id == first && !it.state.isFinished })
    }

    @Test
    fun cancel_removesTheWork() {
        scheduler.schedule(task("a", now + 60_000), now + 60_000)
        scheduler.cancel("a")
        assertTrue(active("a").isEmpty())
    }

    @Test
    fun reconcileAll_schedulesOpenDatedTasksOfKeptCardsOnly() = runBlocking {
        val dao = db.cardDao()
        db.captureDao().insertCapture(CaptureEntity("cap1", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        db.captureDao().insertCapture(CaptureEntity("cap2", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        dao.insertDraftAsCard(CardEntity("kept", "T", "S", "B", CardStatus.KEPT, 1, 1, "", "v2"), "cap1", emptyList(), emptyList())
        dao.insertDraftAsCard(CardEntity("inbox", "T", "S", "B", CardStatus.INBOX, 1, 1, "", "v2"), "cap2", emptyList(), emptyList())
        dao.insertTask(CardTaskEntity("future", "kept", "x", false, now + 60_000, true, 0, 1))
        dao.insertTask(CardTaskEntity("past", "kept", "x", false, now - 60_000, true, 1, 1))
        dao.insertTask(CardTaskEntity("undated", "kept", "x", false, null, false, 2, 1))
        dao.insertTask(CardTaskEntity("inboxTask", "inbox", "x", false, now + 60_000, true, 0, 1))
        scheduler.reconcileAll()
        assertEquals(1, active("future").size)
        assertTrue(active("past").isEmpty())
        assertTrue(active("undated").isEmpty())
        assertTrue(active("inboxTask").isEmpty())
    }

    @Test
    fun reconcileAll_afterATimeZoneChange_movesADateOnlyReminderToNineLocal() = runBlocking {
        val dao = db.cardDao()
        db.captureDao().insertCapture(CaptureEntity("cap1", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        dao.insertDraftAsCard(CardEntity("kept", "T", "S", "B", CardStatus.KEPT, 1, 1, "", "v2"), "cap1", emptyList(), emptyList())
        val day = 86_400_000L
        dao.insertTask(CardTaskEntity("dateOnly", "kept", "x", false, now + 3 * day, false, 0, 1))
        scheduler.reconcileAll()
        // 09:00 UTC on the due date is 1 hour after the due instant (08:00 UTC).
        assertEquals(3 * day + 3_600_000L, active("dateOnly").single().initialDelayMillis)
        zone = ZoneId.of("Asia/Tokyo")
        scheduler.reconcileAll()
        // 09:00 in Tokyo on 18 January is 00:00 UTC, 8 hours before the due instant.
        assertEquals(3 * day - 8 * 3_600_000L, active("dateOnly").single().initialDelayMillis)
    }
}
