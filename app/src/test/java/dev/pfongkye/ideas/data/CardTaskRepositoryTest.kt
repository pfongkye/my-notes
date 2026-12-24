package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.IdeaDraft
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardTaskRepositoryTest {
    private lateinit var db: IdeasDatabase
    private lateinit var dao: CardDao
    private lateinit var repo: CardRepository
    private var nextId = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        dao = db.cardDao()
        repo = CardRepository(db, dao)
    }

    @After
    fun tearDown() = db.close()

    private fun addCard(status: CardStatus = CardStatus.INBOX, kind: CardKind = CardKind.IDEA): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        val id = "card${nextId++}"
        assertTrue(dao.insertDraftAsCard(CardEntity(id, "T", "S", "B", status, 1, 1, "", "v2", kind = kind), capture, emptyList(), emptyList()))
        id
    }

    private fun texts(cardId: String) = runBlocking { dao.tasksOf(cardId).map { it.text } }

    private fun positions(cardId: String) = runBlocking { dao.tasksOf(cardId).map { it.position } }

    @Test
    fun kindConverter_roundTripsEveryKind() {
        val converters = Converters()
        CardKind.entries.forEach { assertEquals(it, converters.stringToCardKind(converters.cardKindToString(it))) }
    }

    @Test
    fun cardKindIsStoredAndReadBack() = runBlocking {
        val id = addCard(kind = CardKind.TODO)
        assertEquals(CardKind.TODO, dao.getCard(id)!!.kind)
        repo.setKind(id, CardKind.NOTE)
        val card = dao.getCard(id)!!
        assertEquals(CardKind.NOTE, card.kind)
        assertTrue(card.userEditedFields.split(',').contains(CardField.KIND))
    }

    @Test
    fun addTask_appendsAtTheEnd_trimsText_andRefusesBlank() = runBlocking {
        val id = addCard()
        val first = repo.addTask(id, "  Buy milk  ")!!
        repo.addTask(id, "Call Sam")
        assertNull(repo.addTask(id, "   "))
        assertNull(repo.addTask("missing", "x"))

        assertEquals("Buy milk", first.text)
        assertEquals(listOf("Buy milk", "Call Sam"), texts(id))
        assertEquals(listOf(0, 1), positions(id))
        assertTrue(dao.getCard(id)!!.userEditedFields.split(',').contains(CardField.TASKS))
    }

    @Test
    fun editTaskText_changesTheText_andRefusesBlank() = runBlocking {
        val id = addCard()
        val task = repo.addTask(id, "Buy milk")!!
        assertTrue(repo.editTaskText(task.id, "Buy oat milk"))
        assertFalse(repo.editTaskText(task.id, " "))
        assertFalse(repo.editTaskText("missing", "x"))
        assertEquals(listOf("Buy oat milk"), texts(id))
    }

    @Test
    fun setTaskDone_ticksAndUnticks() = runBlocking {
        val id = addCard()
        val task = repo.addTask(id, "Buy milk")!!
        assertTrue(repo.setTaskDone(task.id, true))
        assertTrue(dao.getTask(task.id)!!.done)
        repo.setTaskDone(task.id, false)
        assertFalse(dao.getTask(task.id)!!.done)
        assertFalse(repo.setTaskDone("missing", true))
    }

    @Test
    fun setTaskDue_setsAndRemovesTheDate_andDropsTheTimeFlagWithoutADate() = runBlocking {
        val id = addCard()
        val task = repo.addTask(id, "Buy milk")!!
        repo.setTaskDue(task.id, 5_000, true)
        assertEquals(5_000L, dao.getTask(task.id)!!.dueAt)
        assertTrue(dao.getTask(task.id)!!.dueHasTime)
        repo.setTaskDue(task.id, 9_000, false)
        assertFalse(dao.getTask(task.id)!!.dueHasTime)
        repo.setTaskDue(task.id, null, true)
        assertNull(dao.getTask(task.id)!!.dueAt)
        assertFalse(dao.getTask(task.id)!!.dueHasTime)
    }

    @Test
    fun moveTask_swapsNeighbours_isANoOpAtTheEnds_andKeepsPositionsContiguous() = runBlocking {
        val id = addCard()
        val a = repo.addTask(id, "a")!!
        val b = repo.addTask(id, "b")!!
        val c = repo.addTask(id, "c")!!

        assertFalse(repo.moveTask(a.id, -1))
        assertFalse(repo.moveTask(c.id, 1))
        assertEquals(listOf("a", "b", "c"), texts(id))

        assertTrue(repo.moveTask(c.id, -1))
        assertEquals(listOf("a", "c", "b"), texts(id))
        assertTrue(repo.moveTask(a.id, 1))
        assertEquals(listOf("c", "a", "b"), texts(id))
        assertEquals(listOf(0, 1, 2), positions(id))
        assertFalse(repo.moveTask("missing", 1))
        assertNotNull(b)
    }

    @Test
    fun deleteTask_renumbersTheRest_andNewItemsGoAtTheEnd() = runBlocking {
        val id = addCard()
        repo.addTask(id, "a")
        val b = repo.addTask(id, "b")!!
        repo.addTask(id, "c")

        assertTrue(repo.deleteTask(b.id))
        assertFalse(repo.deleteTask(b.id))
        assertEquals(listOf("a", "c"), texts(id))
        assertEquals(listOf(0, 1), positions(id))
        repo.addTask(id, "d")
        assertEquals(listOf("a", "c", "d"), texts(id))
        assertEquals(listOf(0, 1, 2), positions(id))
    }

    @Test
    fun deletingTheCard_deletesItsTasks() = runBlocking {
        val id = addCard()
        val other = addCard()
        val task = repo.addTask(id, "a")!!
        repo.addTask(other, "keep")

        repo.delete(id)

        assertNull(dao.getTask(task.id))
        assertEquals(listOf("keep"), texts(other))
    }

    @Test
    fun cardWithDetails_carriesTheTasks() = runBlocking {
        val id = addCard()
        repo.addTask(id, "a")
        repo.addTask(id, "b")
        assertEquals(setOf("a", "b"), dao.observeCard(id).first()!!.tasks.map { it.text }.toSet())
        assertEquals(2, dao.observeCards().first().single { it.card.id == id }.tasks.size)
    }

    @Test
    fun setEvent_storesTheDates_dropsABadEnd_andClears() = runBlocking {
        val id = addCard()
        repo.setEvent(id, 1_000, 5_000, false)
        assertEquals(1_000L, dao.getCard(id)!!.eventStartAt)
        assertEquals(5_000L, dao.getCard(id)!!.eventEndAt)
        repo.setEvent(id, 1_000, 500, true)
        assertNull(dao.getCard(id)!!.eventEndAt)
        assertTrue(dao.getCard(id)!!.eventAllDay)
        repo.setEvent(id, null, 7_000, true)
        val cleared = dao.getCard(id)!!
        assertNull(cleared.eventStartAt)
        assertNull(cleared.eventEndAt)
        assertFalse(cleared.eventAllDay)
    }

    @Test
    fun dueSoon_includesOverdue_excludesDoneArchivedLaterAndUndated() = runBlocking {
        val now = 1_000_000L
        val window = DUE_SOON_WINDOW_MS
        val inbox = addCard(CardStatus.INBOX)
        val kept = addCard(CardStatus.KEPT)
        val archived = addCard(CardStatus.ARCHIVED)
        val later = addCard(CardStatus.KEPT)
        val done = addCard(CardStatus.KEPT)
        val undated = addCard(CardStatus.KEPT)
        suspend fun task(card: String, dueAt: Long?, done: Boolean = false) {
            val t = repo.addTask(card, "t")!!
            repo.setTaskDue(t.id, dueAt, true)
            if (done) repo.setTaskDone(t.id, true)
        }
        task(inbox, now + 1_000)
        task(kept, now - 5 * 86_400_000L)
        task(archived, now + 1_000)
        task(later, now + window + 1)
        task(done, now + 1_000, done = true)
        task(undated, null)

        assertEquals(setOf(inbox, kept), repo.observeDueSoonCardIds(now).first())
        // The edge of the window is included.
        task(later, now + window)
        assertEquals(setOf(inbox, kept, later), repo.observeDueSoonCardIds(now).first())
        assertEquals(listOf(kept, inbox, later), repo.observeDueSoonTasks(now).first().map { it.cardId })
    }

    @Test
    fun remindableTasks_areTheOpenDatedTasksOfKeptCards() = runBlocking {
        val kept = addCard(CardStatus.KEPT)
        val inbox = addCard(CardStatus.INBOX)
        repo.setTaskDue(repo.addTask(kept, "k")!!.id, 10, true)
        repo.setTaskDue(repo.addTask(inbox, "i")!!.id, 10, true)
        assertEquals(listOf("k"), dao.remindableTasks().map { it.text })
    }

    @Test
    fun refreshFromDraft_neverTouchesTasksKindOrEvent() = runBlocking {
        dao.insertDraftAsCard(
            CardEntity("c1", "T", "S", "B", CardStatus.INBOX, 1, 1, "", "v2", kind = CardKind.TODO),
            run {
                db.captureDao().insertCapture(CaptureEntity("capX", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
                "capX"
            },
            emptyList(), emptyList(),
        )
        val task = repo.addTask("c1", "Buy milk")!!
        repo.setTaskDue(task.id, 5_000, true)
        repo.setEvent("c1", 1_000, null, false)

        assertTrue(dao.refreshFromDraft("capX", IdeaDraft("Fresh", "Fresh S", "Fresh B", listOf("n"), listOf("q?"), "structure.v2", tasks = listOf(dev.pfongkye.ideas.ai.TaskDraft("From AI", null, false))), 9))

        val card = dao.getCard("c1")!!
        assertEquals("Fresh", card.title)
        assertEquals(CardKind.TODO, card.kind)
        assertEquals(1_000L, card.eventStartAt)
        assertEquals(listOf("Buy milk"), texts("c1"))
        assertEquals(5_000L, dao.getTask(task.id)!!.dueAt)
    }

    @Test
    fun pipelineStore_storesTasksAndEventOfATodoDraftInInbox() = runBlocking {
        db.captureDao().insertCapture(
            CaptureEntity("todoCap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null, requestedKind = CardKind.TODO),
        )
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(java.io.File("."), db.captureDao(), dao)
        val draft = IdeaDraft(
            "Errands", "S", "B", emptyList(), emptyList(), "structure.v3",
            tasks = listOf(
                dev.pfongkye.ideas.ai.TaskDraft("Buy milk", 5_000L, true),
                dev.pfongkye.ideas.ai.TaskDraft("Call the dentist", null, false),
            ),
            event = dev.pfongkye.ideas.ai.EventDraft(9_000L, 9_900L, false, "Meeting"),
        )

        assertTrue(store.createCard("todoCap", draft))

        val card = dao.observeCardForCapture("todoCap").first()!!
        assertEquals(CardStatus.INBOX, card.card.status)
        assertEquals(CardKind.TODO, card.card.kind)
        assertEquals(9_000L, card.card.eventStartAt)
        assertEquals(9_900L, card.card.eventEndAt)
        val tasks = dao.tasksOf(card.card.id)
        assertEquals(listOf("Buy milk", "Call the dentist"), tasks.map { it.text })
        assertEquals(listOf(0, 1), tasks.map { it.position })
        assertEquals(listOf(5_000L, null), tasks.map { it.dueAt })
        assertEquals(listOf(true, false), tasks.map { it.dueHasTime })
        assertTrue(tasks.none { it.done })
        // Inbox cards are not reminded until the user keeps them.
        assertTrue(dao.remindableTasks().isEmpty())
    }

    @Test
    fun pipelineStore_ignoresTasksOfAnIdeaDraft() = runBlocking {
        db.captureDao().insertCapture(CaptureEntity("ideaCap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(java.io.File("."), db.captureDao(), dao)
        val draft = IdeaDraft(
            "T", "S", "B", emptyList(), emptyList(), "structure.v2",
            tasks = listOf(dev.pfongkye.ideas.ai.TaskDraft("x", null, false)),
            event = dev.pfongkye.ideas.ai.EventDraft(1L, null, true),
        )
        assertTrue(store.createCard("ideaCap", draft))
        val card = dao.observeCardForCapture("ideaCap").first()!!
        assertTrue(dao.tasksOf(card.card.id).isEmpty())
        assertNull(card.card.eventStartAt)
    }

    @Test
    fun pipelineStore_metaCarriesTheRequestedKindAndCreationTime() = runBlocking {
        db.captureDao().insertCapture(
            CaptureEntity("c9", CaptureType.VOICE, 123, 123, CaptureStatus.PROCESSING, null, requestedKind = CardKind.NOTE),
        )
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(java.io.File("."), db.captureDao(), dao)
        val meta = store.captureMeta("c9")
        assertEquals(CardKind.NOTE, meta.kind)
        assertEquals(123L, meta.createdAt)
        assertEquals(CardKind.IDEA, store.captureMeta("missing").kind)
    }

    @Test
    fun pipelineStore_copiesTheRequestedKindOfTheCaptureToTheCard() = runBlocking {
        db.captureDao().insertCapture(
            CaptureEntity("todoCap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null, requestedKind = CardKind.TODO),
        )
        db.captureDao().insertCapture(CaptureEntity("ideaCap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(java.io.File("."), db.captureDao(), dao)
        val draft = IdeaDraft("T", "S", "B", emptyList(), emptyList(), "structure.v2")

        assertTrue(store.createCard("todoCap", draft))
        assertTrue(store.createCard("ideaCap", draft))

        assertEquals(CardKind.TODO, dao.observeCardForCapture("todoCap").first()!!.card.kind)
        assertEquals(CardKind.IDEA, dao.observeCardForCapture("ideaCap").first()!!.card.kind)
        assertEquals(CardStatus.INBOX, dao.observeCardForCapture("todoCap").first()!!.card.status)
    }
}
