package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.tasks.FakeReminderScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Every path that changes a task or a card must plan its reminders again. These fail without the scheduling calls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardReminderSchedulingTest {
    private lateinit var db: IdeasDatabase
    private lateinit var dao: CardDao
    private lateinit var repo: CardRepository
    private val fake = FakeReminderScheduler()
    private val now = 1_800_000_000_000L
    private val hour = 3_600_000L
    private var nextId = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        dao = db.cardDao()
        repo = CardRepository(db, dao, zone = { ZoneId.of("UTC") }, reminders = fake, clock = { now })
    }

    @After
    fun tearDown() = db.close()

    private fun addCard(status: CardStatus): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        val id = "card${nextId++}"
        assertTrue(dao.insertDraftAsCard(CardEntity(id, "T$id", "S", "B", status, 1, 1, "", "v2"), capture, emptyList(), emptyList()))
        id
    }

    private fun addTask(cardId: String): String = runBlocking { repo.addTask(cardId, "Task", now)!!.id }

    private fun setDue(taskId: String, at: Long?) = runBlocking { repo.setTaskDue(taskId, at, true) }

    @Test
    fun settingADue_onAKeptCard_schedulesIt() {
        val task = addTask(addCard(CardStatus.KEPT))
        assertTrue(fake.scheduled.isEmpty())
        setDue(task, now + hour)
        assertEquals(mapOf(task to now + hour), fake.scheduled)
    }

    @Test
    fun settingADue_onAnInboxCard_schedulesNothing() {
        val task = addTask(addCard(CardStatus.INBOX))
        setDue(task, now + hour)
        assertTrue(fake.scheduled.isEmpty())
    }

    @Test
    fun aDueInThePast_isNotScheduled() {
        val task = addTask(addCard(CardStatus.KEPT))
        setDue(task, now - hour)
        assertTrue(fake.scheduled.isEmpty())
    }

    @Test
    fun changingTheDue_replacesTheTime_andRemovingItCancels() {
        val task = addTask(addCard(CardStatus.KEPT))
        setDue(task, now + hour)
        setDue(task, now + 2 * hour)
        assertEquals(mapOf(task to now + 2 * hour), fake.scheduled)
        setDue(task, null)
        assertTrue(fake.scheduled.isEmpty())
        assertTrue(task in fake.cancelled)
    }

    @Test
    fun tickingDone_cancelsAndDismisses_unticking_schedulesAgain() = runBlocking {
        val task = addTask(addCard(CardStatus.KEPT))
        setDue(task, now + hour)
        repo.setTaskDone(task, true)
        assertTrue(fake.scheduled.isEmpty())
        assertTrue(task in fake.dismissed)
        repo.setTaskDone(task, false)
        assertEquals(mapOf(task to now + hour), fake.scheduled)
    }

    @Test
    fun deletingTheTask_cancelsAndDismisses() = runBlocking {
        val task = addTask(addCard(CardStatus.KEPT))
        setDue(task, now + hour)
        repo.deleteTask(task)
        assertTrue(fake.scheduled.isEmpty())
        assertTrue(task in fake.dismissed)
    }

    @Test
    fun deletingTheCard_cancelsEveryTaskOfIt() = runBlocking {
        val card = addCard(CardStatus.KEPT)
        val a = addTask(card)
        val b = addTask(card)
        setDue(a, now + hour)
        setDue(b, now + 2 * hour)
        repo.delete(card)
        assertTrue(fake.scheduled.isEmpty())
        assertTrue(a in fake.dismissed && b in fake.dismissed)
    }

    @Test
    fun keepingTheCard_schedulesItsOpenDatedTasks_archivingCancelsThem() = runBlocking {
        val card = addCard(CardStatus.INBOX)
        val dated = addTask(card)
        val done = addTask(card)
        addTask(card)
        setDue(dated, now + hour)
        setDue(done, now + hour)
        repo.setTaskDone(done, true)
        assertTrue(fake.scheduled.isEmpty())
        repo.setStatus(card, CardStatus.KEPT)
        assertEquals(mapOf(dated to now + hour), fake.scheduled)
        repo.setStatus(card, CardStatus.ARCHIVED)
        assertTrue(fake.scheduled.isEmpty())
        repo.setStatus(card, CardStatus.KEPT)
        assertEquals(setOf(dated), fake.scheduled.keys)
        repo.setStatus(card, CardStatus.INBOX)
        assertTrue(fake.scheduled.isEmpty())
    }

    @Test
    fun merge_plansTheMovedTasksForTheKeptCardStatus_andUndoPlansBothCards() = runBlocking {
        val kept = addCard(CardStatus.KEPT)
        val absorbed = addCard(CardStatus.KEPT)
        val task = addTask(absorbed)
        setDue(task, now + hour)
        fake.scheduled.clear()
        fake.cancelled.clear()
        val plan = repo.previewMerge(kept, absorbed)!!
        val snapshot = repo.merge(plan)
        assertNotNull(snapshot)
        assertEquals(kept, dao.getTask(task)!!.cardId)
        assertEquals(mapOf(task to now + hour), fake.scheduled)
        assertTrue(repo.undoMerge(snapshot!!))
        assertEquals(absorbed, dao.getTask(task)!!.cardId)
        assertEquals(mapOf(task to now + hour), fake.scheduled)
    }

    @Test
    fun merge_intoAnInboxCard_cancelsTheReminder_andUndoRestoresIt() = runBlocking {
        val kept = addCard(CardStatus.INBOX)
        val absorbed = addCard(CardStatus.KEPT)
        val task = addTask(absorbed)
        setDue(task, now + hour)
        assertEquals(1, fake.scheduled.size)
        val snapshot = repo.merge(repo.previewMerge(kept, absorbed)!!)!!
        assertTrue(fake.scheduled.isEmpty())
        assertTrue(repo.undoMerge(snapshot))
        assertEquals(mapOf(task to now + hour), fake.scheduled)
    }

    @Test
    fun editingTheTaskText_keepsTheReminder() = runBlocking {
        val task = addTask(addCard(CardStatus.KEPT))
        setDue(task, now + hour)
        repo.editTaskText(task, "New text")
        assertEquals(mapOf(task to now + hour), fake.scheduled)
    }

    @Test
    fun aMissingTask_isNotScheduled() = runBlocking {
        assertTrue(!repo.setTaskDue("nope", now + hour, true))
        assertTrue(fake.scheduled.isEmpty())
    }
}
