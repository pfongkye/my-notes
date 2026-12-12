package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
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
class CardDaoTest {
    private lateinit var db: IdeasDatabase
    private lateinit var dao: CardDao
    private lateinit var repo: CardRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.cardDao()
        repo = CardRepository(db, dao)
        runBlocking {
            db.captureDao().insertCapture(CaptureEntity("cap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
        }
    }

    @After
    fun tearDown() = db.close()

    private fun card(id: String, title: String = "T") =
        CardEntity(id, title, "S", "B", CardStatus.INBOX, 1, 1, "", "structure.v1")

    @Test
    fun insertDraftAsCard_neverOverwritesAnExistingCard() = runBlocking {
        assertTrue(dao.insertDraftAsCard(card("c1", "first"), "cap", listOf("a"), listOf("q?")))
        assertFalse(dao.insertDraftAsCard(card("c2", "second"), "cap", listOf("b"), listOf("other")))

        val cards = dao.observeCards().first()
        assertEquals(1, cards.size)
        assertEquals("first", cards[0].card.title)
        assertEquals(listOf("a"), cards[0].tags.map { it.name })
        assertEquals(listOf("q?"), cards[0].questions.map { it.text })
        assertEquals(1, dao.cardCountForCapture("cap"))
    }

    @Test
    fun edits_recordUserEditedFields() = runBlocking {
        dao.insertDraftAsCard(card("c1"), "cap", listOf("a"), listOf("q?"))
        val current = dao.observeCard("c1").first()!!.card

        repo.editText(current, "New", "S", "B")
        assertEquals("title", dao.observeCard("c1").first()!!.card.userEditedFields)

        repo.editTags("c1", listOf("x", "y"))
        repo.editQuestions("c1", listOf("why?"))
        val after = dao.observeCard("c1").first()!!
        assertEquals(setOf("title", "tags", "questions"), after.card.userEditedFields.split(',').toSet())
        assertEquals("New", after.card.title)
        assertEquals(setOf("x", "y"), after.tags.map { it.name }.toSet())
        assertEquals(listOf("why?"), after.questions.map { it.text })
    }
}
