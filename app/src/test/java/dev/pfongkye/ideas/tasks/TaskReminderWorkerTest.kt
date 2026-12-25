package dev.pfongkye.ideas.tasks

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import dev.pfongkye.ideas.MainActivity
import dev.pfongkye.ideas.data.CaptureEntity
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardDao
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TaskReminderWorkerTest {
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var dao: CardDao
    private lateinit var manager: NotificationManager
    private val dueAt = 1_900_000_000_000L

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        dao = db.cardDao()
        manager = context.getSystemService(NotificationManager::class.java)
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        TaskReminderWorker.daoProvider = { dao }
        runBlocking {
            db.captureDao().insertCapture(CaptureEntity("cap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
            dao.insertDraftAsCard(
                CardEntity("card", "Weekend trip", "S", "B", CardStatus.KEPT, 1, 1, "", "v2"), "cap", emptyList(), emptyList(),
            )
            dao.insertTask(CardTaskEntity("task", "card", "Call the plumber", false, dueAt, true, 0, 1))
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun run(taskId: String = "task", due: Long = dueAt): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<TaskReminderWorker>(context)
            .setInputData(workDataOf(TaskReminderWorker.KEY_TASK_ID to taskId, TaskReminderWorker.KEY_DUE_AT to due))
            .build()
            .doWork()
    }

    private fun posted() = shadowOf(manager).allNotifications

    @Test
    fun validTask_postsTheNotification() {
        assertEquals(ListenableWorker.Result.success(), run())
        val notification = posted().single()
        val shadow = shadowOf(notification)
        assertEquals("Call the plumber", shadow.contentTitle.toString())
        assertTrue(shadow.contentText.toString().contains("Weekend trip"))
        assertEquals(TaskNotifier.CHANNEL_ID, notification.channelId)
        assertNotNull(shadowOf(manager).getNotification(TaskNotifier.notificationId("task")))
    }

    @Test
    fun tappingTheNotification_opensTheCard() {
        run()
        val intent = shadowOf(posted().single().contentIntent).savedIntent
        assertEquals("card", intent.getStringExtra(TaskNotifier.EXTRA_CARD_ID))
        assertEquals(MainActivity::class.java.name, intent.component?.className)
    }

    @Test
    fun doneTask_postsNothing() {
        runBlocking { dao.setTaskDone("task", true) }
        run()
        assertTrue(posted().isEmpty())
    }

    @Test
    fun deletedTask_postsNothing() {
        runBlocking { dao.deleteTaskRow("task") }
        assertEquals(ListenableWorker.Result.success(), run())
        assertTrue(posted().isEmpty())
    }

    @Test
    fun deletedCard_postsNothing() {
        runBlocking { dao.deleteCard("card") }
        run()
        assertTrue(posted().isEmpty())
    }

    @Test
    fun archivedOrInboxCard_postsNothing() {
        runBlocking { dao.setStatus("card", CardStatus.ARCHIVED, 2) }
        run()
        assertTrue(posted().isEmpty())
        runBlocking { dao.setStatus("card", CardStatus.INBOX, 3) }
        run()
        assertTrue(posted().isEmpty())
    }

    @Test
    fun staleWork_afterTheDueDateChanged_postsNothing() {
        runBlocking { dao.setTaskDue("task", dueAt + 86_400_000, true) }
        run(due = dueAt)
        assertTrue(posted().isEmpty())
        run(due = dueAt + 86_400_000)
        assertEquals(1, posted().size)
    }

    @Test
    fun permissionDenied_doesNotCrashAndPostsNothing() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(ListenableWorker.Result.success(), run())
        assertTrue(posted().isEmpty())
        assertFalse(TaskNotifier(context).hasPermission())
    }

    @Test
    fun missingInput_fails() = runBlocking {
        val result = TestListenableWorkerBuilder<TaskReminderWorker>(context).build().doWork()
        assertEquals(ListenableWorker.Result.failure(), result)
    }

    @Test
    fun cancel_removesTheShownNotification() {
        run()
        TaskNotifier(context).cancel("task")
        assertTrue(posted().isEmpty())
    }
}
