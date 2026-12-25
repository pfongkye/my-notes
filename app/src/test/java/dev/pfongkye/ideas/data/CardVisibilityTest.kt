package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
class CardVisibilityTest {
    private lateinit var db: IdeasDatabase
    private lateinit var cards: CardDao
    private lateinit var search: SearchRepository
    private lateinit var repo: CardRepository
    private var nextId = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        cards = db.cardDao()
        search = SearchRepository(db, db.searchDao())
        repo = CardRepository(db, cards, modelId = { MODEL })
    }

    @After
    fun tearDown() = db.close()

    /** A card whose tasks are [tasks] (true = done). Returns the card id. */
    private fun addCard(
        title: String,
        kind: CardKind = CardKind.IDEA,
        status: CardStatus = CardStatus.KEPT,
        tasks: List<Boolean> = emptyList(),
        tags: List<String> = emptyList(),
        at: Long = 1,
    ): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, at, at, CaptureStatus.DONE, null))
        val id = "card${nextId++}"
        val rows = tasks.mapIndexed { i, done -> CardTaskEntity("$id-t$i", id, "task $i", done, null, false, i, at) }
        assertTrue(cards.insertDraftAsCard(CardEntity(id, title, "", "", status, at, at, "", "v1", kind = kind), capture, tags, emptyList(), tasks = rows))
        id
    }

    private fun ids(query: String = "", filters: SearchFilters = SearchFilters()) = runBlocking { search.search(query, filters).map { it.cardId }.toSet() }

    private fun vector(cardId: String, vararg values: Float) = runBlocking {
        db.embeddingDao().putAll(listOf(EmbeddingEntity(cardId, MODEL, values.size, dev.pfongkye.ideas.embedding.VectorCodec.encode(values)!!, "h", 1)))
    }

    // ---- derivation

    @Test
    fun completedIsDerivedFromKindAndTasks() {
        assertTrue(CardVisibility.isCompleted(CardKind.TODO, 2, 2))
        assertFalse("one open task", CardVisibility.isCompleted(CardKind.TODO, 1, 2))
        assertFalse("no tasks", CardVisibility.isCompleted(CardKind.TODO, 0, 0))
        assertFalse(CardVisibility.isCompleted(CardKind.IDEA, 2, 2))
        assertFalse(CardVisibility.isCompleted(CardKind.NOTE, 2, 2))
    }

    @Test
    fun hiddenIsArchivedOrCompleted() {
        assertTrue(CardVisibility.isHidden(CardStatus.ARCHIVED, CardKind.IDEA, 0, 0))
        assertTrue(CardVisibility.isHidden(CardStatus.KEPT, CardKind.TODO, 1, 1))
        assertFalse(CardVisibility.isHidden(CardStatus.KEPT, CardKind.TODO, 0, 1))
        assertFalse(CardVisibility.isHidden(CardStatus.INBOX, CardKind.NOTE, 3, 3))
        assertFalse(CardVisibility.isHidden(CardStatus.KEPT, CardKind.TODO, 0, 0))
    }

    @Test
    fun sqlAgreesWithTheKotlinRuleAndFollowsATaskBackToOpen() = runBlocking {
        val allDone = addCard("alldone", CardKind.TODO, tasks = listOf(true, true))
        val oneOpen = addCard("oneopen", CardKind.TODO, tasks = listOf(true, false))
        val noTasks = addCard("notasks", CardKind.TODO)
        val idea = addCard("idea", CardKind.IDEA, tasks = listOf(true))
        val note = addCard("note", CardKind.NOTE, tasks = listOf(true))
        val archived = addCard("archived", status = CardStatus.ARCHIVED)
        assertEquals(setOf(allDone, archived), cards.hiddenCardIds().toSet())
        assertEquals(setOf(oneOpen, noTasks, idea, note), ids("", SearchFilters()))

        // Toggling a task back to open un-completes the card at once: nothing is stored.
        cards.setTaskDone("$allDone-t1", false)
        assertEquals(setOf(archived), cards.hiddenCardIds().toSet())
        assertTrue(allDone in ids())
        cards.setTaskDone("$allDone-t1", true)
        assertFalse(allDone in ids())
    }

    // ---- search

    @Test
    fun defaultSearchHidesArchivedAndCompletedWithAndWithoutAQuery() {
        val live = addCard("zebra live", CardKind.TODO, tasks = listOf(false))
        val done = addCard("zebra done", CardKind.TODO, tasks = listOf(true))
        val old = addCard("zebra old", status = CardStatus.ARCHIVED)
        val idea = addCard("zebra idea")
        for (query in listOf("", "zebra")) {
            assertEquals(setOf(live, idea), ids(query))
            assertEquals(setOf(live, done, old, idea), ids(query, SearchFilters(includeHidden = true)))
        }
        assertEquals(setOf(live, done, old, idea), runBlocking { search.candidates(SearchFilters(includeHidden = true)).keys })
        assertEquals(setOf(live, idea), runBlocking { search.candidates(SearchFilters()).keys })
    }

    @Test
    fun theArchivedChipShowsArchivedWithoutTheToggleButCompletedStaysHidden() {
        val done = addCard("zebra done", CardKind.TODO, tasks = listOf(true))
        val old = addCard("zebra old", status = CardStatus.ARCHIVED)
        val kept = addCard("zebra kept")
        for (query in listOf("", "zebra")) {
            assertEquals(setOf(old), ids(query, SearchFilters(statuses = setOf(CardStatus.ARCHIVED))))
            // Kept shows kept cards that are not completed, unless the toggle is on.
            assertEquals(setOf(kept), ids(query, SearchFilters(statuses = setOf(CardStatus.KEPT))))
            assertEquals(setOf(kept, done), ids(query, SearchFilters(statuses = setOf(CardStatus.KEPT), includeHidden = true)))
            assertEquals(setOf(kept, old), ids(query, SearchFilters(statuses = setOf(CardStatus.KEPT, CardStatus.ARCHIVED))))
        }
    }

    @Test
    fun hiddenRuleCombinesWithTagDateAndSourceFilters() {
        val tagged = addCard("zebra a", tags = listOf("t"), at = 10)
        val taggedDone = addCard("zebra b", CardKind.TODO, tasks = listOf(true), tags = listOf("t"), at = 10)
        val taggedOld = addCard("zebra c", status = CardStatus.ARCHIVED, tags = listOf("t"), at = 5)
        addCard("zebra d", at = 10)
        val tag = runBlocking { search.observeTagCounts().first().single().id }
        for (query in listOf("", "zebra")) {
            assertEquals(setOf(tagged), ids(query, SearchFilters(tagIds = setOf(tag))))
            assertEquals(setOf(tagged, taggedDone, taggedOld), ids(query, SearchFilters(tagIds = setOf(tag), includeHidden = true)))
            assertEquals(setOf(tagged, taggedDone), ids(query, SearchFilters(tagIds = setOf(tag), from = 6, includeHidden = true)))
            assertEquals(setOf(tagged), ids(query, SearchFilters(tagIds = setOf(tag), from = 6)))
            assertEquals(setOf(taggedOld), ids(query, SearchFilters(tagIds = setOf(tag), to = 6, statuses = setOf(CardStatus.ARCHIVED))))
            // Voice is the source of every test card.
            assertEquals(setOf(tagged), ids(query, SearchFilters(tagIds = setOf(tag), sources = setOf(SearchSource.VOICE))))
            assertEquals(setOf(tagged, taggedDone, taggedOld), ids(query, SearchFilters(tagIds = setOf(tag), sources = setOf(SearchSource.VOICE), includeHidden = true)))
        }
    }

    @Test
    fun askRetrievalStillReachesArchivedAndCompletedCards() = runTest {
        val done = addCard("banc solaire done", CardKind.TODO, tasks = listOf(true))
        val old = addCard("banc solaire old", status = CardStatus.ARCHIVED)
        val live = addCard("banc solaire live")
        // The same lambdas as IdeasApp.answerRetriever.
        val retriever = AnswerRetriever(
            keyword = { word -> search.search(word, SearchFilters.WHOLE_LIBRARY) },
            semantic = { _, _ -> null },
            load = { id -> cards.getCard(id)?.let(AnswerRetriever::sourceOf) },
        )
        assertEquals(setOf(done, old, live), retriever.retrieve("banc solaire", 10).map { it.id }.toSet())
        assertEquals(setOf(live), search.search("banc").map { it.cardId }.toSet())
    }

    // ---- related ideas

    @Test
    fun relatedSuggestionsSkipHiddenCardsButLinkedOnesStayListed() = runBlocking {
        val a = addCard("A")
        val live = addCard("live")
        val done = addCard("done", CardKind.TODO, tasks = listOf(true))
        val old = addCard("old", status = CardStatus.ARCHIVED)
        val linkedDone = addCard("linked done", CardKind.TODO, tasks = listOf(true))
        vector(a, 1f, 0f)
        vector(live, 1f, 0.3f)
        vector(done, 1f, 0.01f)
        vector(old, 1f, 0.02f)
        vector(linkedDone, 1f, 0.03f)
        repo.setLink(a, linkedDone, LinkAction.ACCEPT)

        val state = repo.related(a)
        assertEquals(listOf(live), state.suggestions.map { it.cardId })
        assertEquals(listOf(linkedDone), state.linked.map { it.cardId })
    }

    companion object {
        private const val MODEL = "test-model"
    }
}
