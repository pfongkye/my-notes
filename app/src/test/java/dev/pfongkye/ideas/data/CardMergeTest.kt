package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.pipeline.ProcessingQueue
import dev.pfongkye.ideas.embedding.VectorCodec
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
import java.time.ZoneOffset

/** Pure functions of merge, split, link states and related ideas, then the transactions with the index and the vectors. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CardMergeTest {
    private lateinit var db: IdeasDatabase
    private lateinit var cards: CardDao
    private lateinit var repo: CardRepository
    private lateinit var search: SearchRepository
    private val queued = ArrayList<String>()
    private var nextId = 0
    private val utc = ZoneOffset.UTC

    // 2024-01-02 and 2024-02-03 UTC
    private val day1 = 1_704_153_600_000L
    private val day2 = 1_706_918_400_000L

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        cards = db.cardDao()
        search = SearchRepository(db, db.searchDao())
        val queue = object : ProcessingQueue {
            override suspend fun enqueue(captureId: String) { queued += captureId }
            override suspend fun retry(captureId: String) { queued += captureId }
            override suspend fun stop(captureId: String) = Unit
        }
        repo = CardRepository(db, cards, queue, modelId = { MODEL }, zone = { utc })
    }

    @After
    fun tearDown() = db.close()

    private fun addCard(
        title: String,
        summary: String = "",
        body: String = "",
        tags: List<String> = emptyList(),
        questions: List<String> = emptyList(),
        at: Long = day1,
        edited: String = "",
        transcript: String? = null,
    ): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, at, at, CaptureStatus.DONE, null))
        val id = "card${nextId++}"
        assertTrue(cards.insertDraftAsCard(CardEntity(id, title, summary, body, CardStatus.INBOX, at, at, edited, "v1"), capture, tags, questions))
        if (transcript != null) cards.upsertExtraction(ExtractionEntity("e${nextId++}", capture, null, ExtractionKind.TRANSCRIPT, transcript, "P", "m", null, at))
        id
    }

    /** Adds a second capture to a card, with its own reading. */
    private fun addCapture(cardId: String, transcript: String, at: Long = day2): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, CaptureType.VOICE, at, at, CaptureStatus.DONE, null))
        cards.insertCardCapture(CardCaptureEntity(cardId, capture))
        cards.upsertExtraction(ExtractionEntity("e${nextId++}", capture, null, ExtractionKind.TRANSCRIPT, transcript, "P", "m", null, at))
        capture
    }

    private fun vector(cardId: String, vararg values: Float, hash: String = "h") = runBlocking {
        db.embeddingDao().putAll(listOf(EmbeddingEntity(cardId, MODEL, values.size, VectorCodec.encode(values)!!, hash, 1)))
    }

    private fun hits(query: String) = runBlocking { search.search(query).map { it.cardId } }

    private fun consistent() = SearchIndexSql.isConsistent(db.openHelper.writableDatabase)

    private fun side(id: String) = runBlocking { cards.mergeSide(id)!! }

    // ---- pure functions

    @Test
    fun plan_keptCardWinsTitleAndSummary_otherTitleBecomesAHeadingWithDates() {
        val a = addCard("Solaire", "Résumé A", "Corps A", at = day1)
        val b = addCard("Panneaux", "Résumé B", "Corps B", at = day2)
        val plan = CardMerge.plan(side(a), side(b), utc)
        assertEquals("Solaire", plan.title)
        assertEquals("Résumé A", plan.summary)
        assertFalse(plan.titleFromAbsorbed)
        assertEquals("## Solaire (2024-01-02)\n\nCorps A\n\n---\n\n## Panneaux (2024-02-03)\n\nRésumé B\n\nCorps B", plan.bodyMd)
        assertTrue(plan.absorbedSummaryInBody)
        assertEquals("2024-01-02", plan.keptDate)
        assertEquals("2024-02-03", plan.absorbedDate)
    }

    @Test
    fun plan_emptyTitleAndSummaryOfTheKeptCardAreTakenFromTheOther() {
        val a = addCard("", "", "Corps A")
        val b = addCard("Panneaux", "Résumé B", "Corps B")
        val plan = CardMerge.plan(side(a), side(b), utc)
        assertEquals("Panneaux", plan.title)
        assertEquals("Résumé B", plan.summary)
        assertTrue(plan.titleFromAbsorbed)
        assertTrue(plan.summaryFromAbsorbed)
        assertFalse(plan.absorbedSummaryInBody)
        assertTrue(plan.bodyMd.startsWith("## (2024-01-02)\n\nCorps A"))
        assertTrue(plan.bodyMd.contains("## Panneaux (2024-01-02)"))
    }

    @Test
    fun plan_unionsTagsAndQuestions_andKeepsEveryEditedFieldAndTheBody() {
        val a = addCard("A", tags = listOf("b", "a"), questions = listOf("Quel coût ?", "Quand ?"), edited = "title")
        val b = addCard("B", tags = listOf("c", "a"), questions = listOf("quel coût ?", "Qui ?"), edited = "summary,tags")
        val plan = CardMerge.plan(side(a), side(b), utc)
        assertEquals(listOf("a", "b", "c"), plan.tags)
        assertEquals(listOf("c"), plan.addedTags)
        assertEquals(listOf("Quel coût ?", "Quand ?", "Qui ?"), plan.questions.map { it.text })
        assertEquals(1, plan.addedQuestions)
        assertEquals("title,summary,body,tags", plan.userEditedFields)
        assertEquals(side(b).captureIds, plan.movedCaptureIds)
    }

    @Test
    fun checkSplit_refusesTheOnlyCaptureAndAnUnknownOne() {
        assertEquals(SplitCheck.OK, CardMerge.checkSplit(listOf("a", "b"), "b"))
        assertEquals(SplitCheck.ONLY_CAPTURE, CardMerge.checkSplit(listOf("a"), "a"))
        assertEquals(SplitCheck.NOT_IN_CARD, CardMerge.checkSplit(listOf("a", "b"), "c"))
    }

    @Test
    fun linkRules_stateMachine() {
        for (start in listOf(null, LinkState.SUGGESTED)) {
            assertEquals(LinkState.ACCEPTED, LinkRules.next(start, LinkAction.ACCEPT))
            assertEquals(LinkState.DISMISSED, LinkRules.next(start, LinkAction.DISMISS))
        }
        assertEquals(LinkState.ACCEPTED, LinkRules.next(LinkState.ACCEPTED, LinkAction.ACCEPT))
        assertEquals(LinkState.DISMISSED, LinkRules.next(LinkState.ACCEPTED, LinkAction.DISMISS))
        assertEquals(LinkState.DISMISSED, LinkRules.next(LinkState.DISMISSED, LinkAction.DISMISS))
        assertNull(LinkRules.next(LinkState.DISMISSED, LinkAction.ACCEPT))
    }

    @Test
    fun relatedIdeas_keepsTheClosestAboveTheThresholdAndSkipsSelfAndExcluded() {
        fun v(id: String, vararg x: Float) = EmbeddingVector(id, x.size, VectorCodec.encode(x)!!)
        val own = VectorSearch.normalised(floatArrayOf(1f, 0f))!!
        val all = sequenceOf(v("self", 1f, 0f), v("near", 1f, 0.1f), v("nearer", 1f, 0.01f), v("far", 0f, 1f), v("skip", 1f, 0f), v("other-dim", 1f, 0f, 0f))
        val result = RelatedIdeas.suggest(own, all, "self", setOf("skip"), k = 5, minScore = 0.6f)
        assertEquals(listOf("nearer", "near"), result.map { it.cardId })
        assertEquals(1, RelatedIdeas.suggest(own, all, "self", setOf("skip"), k = 1, minScore = 0.6f).size)
    }

    // ---- merge transaction

    @Test
    fun merge_movesEverythingAndKeepsTheIndexAndVectorsConsistent() = runBlocking {
        val a = addCard("Solaire", "Résumé A", "Corps A", tags = listOf("energie"), questions = listOf("Quel coût ?"), transcript = "installer des panneaux")
        val b = addCard("Éolien", "Résumé B", "Corps B", tags = listOf("vent"), questions = listOf("Quel mât ?"), at = day2, transcript = "mesurer la turbine")
        vector(a, 1f, 0f)
        vector(b, 0f, 1f)
        val plan = repo.previewMerge(a, b)!!

        val snapshot = repo.merge(plan)
        assertNotNull(snapshot)

        assertNull(cards.getCard(b))
        val merged = cards.getCard(a)!!
        assertEquals("Solaire", merged.title)
        assertEquals(plan.bodyMd, merged.bodyMd)
        assertTrue(merged.userEditedFields.split(',').contains("body"))
        assertEquals(2, cards.captureIdsForCard(a).size)
        assertEquals(setOf("energie", "vent"), side(a).tags.toSet())
        assertEquals(listOf("Quel coût ?", "Quel mât ?"), cards.questionsOf(a).map { it.text })
        // Index: words of both cards find the kept card, and nothing is left for the absorbed one.
        assertEquals(listOf(a), hits("turbine"))
        assertEquals(listOf(a), hits("panneaux"))
        assertEquals(listOf(a), hits("vent"))
        assertTrue(consistent())
        // Vectors: the absorbed row is gone, the kept row is the mean of both until it is embedded again.
        assertNull(cards.embeddingOf(b))
        val row = cards.embeddingOf(a)!!
        assertEquals(MERGED_VECTOR_HASH, row.textHash)
        val mean = VectorCodec.decode(row.vector)
        assertEquals(0.7071f, mean[0], 0.001f)
        assertEquals(0.7071f, mean[1], 0.001f)
        // The origin is recorded.
        val links = cards.linksOfCard(a)
        assertEquals(listOf(LinkKind.MERGED_FROM), links.map { it.kind })
        assertEquals(b, links.single().toCardId)
    }

    @Test
    fun merge_withoutAVectorOnOneSide_dropsTheStaleVector() = runBlocking {
        val a = addCard("A", "", "x")
        val b = addCard("B", "", "y")
        vector(a, 1f, 0f)
        repo.merge(repo.previewMerge(a, b)!!)
        assertNull(cards.embeddingOf(a))
    }

    @Test
    fun merge_refusesAPlanThatIsOutOfDate() = runBlocking {
        val a = addCard("A", "", "x")
        val b = addCard("B", "", "y")
        val plan = repo.previewMerge(a, b)!!
        repo.editText(cards.getCard(b)!!, "B", "", "y changed")
        assertNull(repo.merge(plan))
        assertNotNull(cards.getCard(b))
        assertEquals(2, db.embeddingDao().countCards())
        assertTrue(consistent())
    }

    @Test
    fun merge_carriesLinksOfTheAbsorbedCardIncludingDismissedPairs() = runBlocking {
        val a = addCard("A")
        val b = addCard("B")
        val x = addCard("X")
        val y = addCard("Y")
        assertEquals(LinkState.ACCEPTED, repo.setLink(b, x, LinkAction.ACCEPT))
        assertEquals(LinkState.DISMISSED, repo.setLink(y, b, LinkAction.DISMISS))
        assertEquals(LinkState.ACCEPTED, repo.setLink(a, b, LinkAction.ACCEPT))

        repo.merge(repo.previewMerge(a, b)!!)

        assertEquals(LinkState.ACCEPTED, cards.relatedLink(a, x)?.state)
        assertEquals(LinkState.DISMISSED, cards.relatedLink(a, y)?.state)
        assertNull(cards.relatedLink(a, b))
        assertTrue(cards.linksOfCard(b).none { it.kind == LinkKind.RELATED })
        // Nothing dangling is left for the removed card but the record of the merge.
        assertEquals(listOf(LinkKind.MERGED_FROM), cards.linksOfCard(b).map { it.kind })
    }

    // ---- undo

    @Test
    fun undo_restoresBothCardsTheIndexTheVectorsAndTheLinks() = runBlocking {
        val a = addCard("Solaire", "Résumé A", "Corps A", tags = listOf("energie"), questions = listOf("Quel coût ?"), transcript = "installer des panneaux", edited = "title")
        val b = addCard("Éolien", "Résumé B", "Corps B", tags = listOf("vent"), questions = listOf("Quel mât ?"), at = day2, transcript = "mesurer la turbine")
        val x = addCard("X")
        vector(a, 1f, 0f)
        vector(b, 0f, 1f)
        repo.setLink(b, x, LinkAction.ACCEPT)
        val before = listOf(a, b).map { cards.getCard(it)!! }
        val sidesBefore = listOf(a, b).map { side(it) }
        val embeddingsBefore = listOf(a, b).map { cards.embeddingOf(it)!!.textHash to cards.embeddingOf(it)!!.vector.toList() }
        val linksBefore = cards.linksOfCard(b).map { it.fromCardId to it.toCardId }

        val snapshot = repo.merge(repo.previewMerge(a, b)!!)!!
        assertTrue(repo.undoMerge(snapshot))

        assertEquals(before, listOf(a, b).map { cards.getCard(it) })
        assertEquals(sidesBefore.map { it.tags }, listOf(a, b).map { side(it).tags })
        assertEquals(sidesBefore.map { it.captureIds }, listOf(a, b).map { side(it).captureIds })
        assertEquals(sidesBefore.map { s -> s.questions.map { it.text } }, listOf(a, b).map { side(it).questions.map { q -> q.text } })
        assertEquals(embeddingsBefore, listOf(a, b).map { cards.embeddingOf(it)!!.textHash to cards.embeddingOf(it)!!.vector.toList() })
        assertEquals(linksBefore, cards.linksOfCard(b).map { it.fromCardId to it.toCardId })
        assertTrue(cards.linksOfCard(a).none { it.kind == LinkKind.MERGED_FROM })
        assertEquals(listOf(b), hits("turbine"))
        assertEquals(listOf(a), hits("panneaux"))
        assertTrue(hits("turbine").none { it == a })
        assertTrue(consistent())
    }

    @Test
    fun undo_leavesACaptureBothCardsHadOnTheKeptCard() = runBlocking {
        val a = addCard("A", "", "x")
        val b = addCard("B", "", "y")
        val shared = cards.captureIdsForCard(b).single()
        cards.insertCardCapture(CardCaptureEntity(a, shared))
        val own = cards.captureIdsForCard(a).filter { it != shared }
        val sidesBefore = listOf(a, b).map { side(it).captureIds.toSet() }

        val snapshot = repo.merge(repo.previewMerge(a, b)!!)!!
        assertTrue(repo.undoMerge(snapshot))

        assertEquals(sidesBefore, listOf(a, b).map { side(it).captureIds.toSet() })
        assertTrue(shared in cards.captureIdsForCard(a))
        assertEquals(own.toSet() + shared, cards.captureIdsForCard(a).toSet())
        assertTrue(consistent())
    }

    @Test
    fun undo_isRefusedAfterTheKeptCardWasEdited_andChangesNothing() = runBlocking {
        val a = addCard("A", "", "x")
        val b = addCard("B", "", "y")
        val snapshot = repo.merge(repo.previewMerge(a, b)!!)!!
        Thread.sleep(5)
        repo.editText(cards.getCard(a)!!, "A edited", "", "x")

        assertFalse(repo.undoMerge(snapshot))
        assertNull(cards.getCard(b))
        assertEquals("A edited", cards.getCard(a)!!.title)
        assertTrue(consistent())
    }

    // ---- links and related ideas

    @Test
    fun setLink_followsTheStateMachineInBothDirections() = runBlocking {
        val a = addCard("A")
        val b = addCard("B")
        assertEquals(LinkState.ACCEPTED, repo.setLink(a, b, LinkAction.ACCEPT))
        // The pair is the same seen from the other card: one row only.
        assertEquals(LinkState.ACCEPTED, repo.setLink(b, a, LinkAction.ACCEPT))
        assertEquals(1, cards.linksOfCard(a).size)
        assertEquals(LinkState.DISMISSED, repo.setLink(b, a, LinkAction.DISMISS))
        assertNull(repo.setLink(a, b, LinkAction.ACCEPT))
        assertEquals(LinkState.DISMISSED, cards.relatedLink(a, b)?.state)
        assertNull(repo.setLink(a, a, LinkAction.ACCEPT))
        assertNull(repo.setLink(a, "missing", LinkAction.ACCEPT))
    }

    @Test
    fun related_suggestsAboveTheThreshold_hidesDismissed_andShowsAcceptedOnBothCards() = runBlocking {
        val a = addCard("A")
        val near = addCard("Near")
        val far = addCard("Far")
        val nearer = addCard("Nearer")
        vector(a, 1f, 0f)
        vector(near, 1f, 0.2f)
        vector(nearer, 1f, 0.05f)
        vector(far, 0f, 1f)

        assertEquals(listOf(nearer, near), repo.related(a).suggestions.map { it.cardId })

        repo.setLink(a, near, LinkAction.DISMISS)
        assertEquals(listOf(nearer), repo.related(a).suggestions.map { it.cardId })
        assertTrue(repo.related(near).suggestions.none { it.cardId == a })

        repo.setLink(a, nearer, LinkAction.ACCEPT)
        val state = repo.related(a)
        assertTrue(state.suggestions.isEmpty())
        assertEquals(listOf(nearer), state.linked.map { it.cardId })
        assertEquals(listOf(a), repo.related(nearer).linked.map { it.cardId })
        assertEquals(1, state.count)
        // A link is not text: it changes nothing in the search index.
        assertTrue(consistent())
    }

    @Test
    fun related_isEmptyWithoutAModelOrAVector_andNeverNeedsTheNetwork() = runBlocking {
        val a = addCard("A")
        val b = addCard("B")
        vector(b, 1f, 0f)
        assertTrue(repo.related(a).suggestions.isEmpty())
        val noModel = CardRepository(db, cards)
        vector(a, 1f, 0f)
        assertTrue(noModel.related(a).suggestions.isEmpty())
        assertEquals(listOf(b), repo.related(a).suggestions.map { it.cardId })
    }

    @Test
    fun deletingACard_removesItsLinks() = runBlocking {
        val a = addCard("A")
        val b = addCard("B")
        repo.setLink(a, b, LinkAction.ACCEPT)
        repo.delete(b)
        assertTrue(cards.linksOfCard(a).isEmpty())
        assertTrue(cards.linksOfCard(b).isEmpty())
    }

    // ---- split

    @Test
    fun split_detachesOneCaptureAndQueuesItThroughTheNormalPipeline() = runBlocking {
        val a = addCard("A", "S", "B", transcript = "premier texte alpha")
        val second = addCapture(a, "second texte omega")
        vector(a, 1f, 0f)
        assertEquals(listOf(a), hits("omega"))

        assertTrue(repo.split(a, second))

        assertEquals(listOf(second), queued)
        assertEquals(1, cards.captureIdsForCard(a).size)
        assertFalse(second in cards.captureIdsForCard(a))
        assertEquals(CaptureStatus.QUEUED, db.captureDao().getCapture(second)!!.status)
        // The card keeps its own content and loses the detached capture's reading from the index.
        assertEquals("S", cards.getCard(a)!!.summary)
        assertEquals(listOf(a), hits("alpha"))
        assertTrue(hits("omega").isEmpty())
        assertNull(cards.embeddingOf(a))
        assertTrue(consistent())
        // The capture has no card now, so the pipeline's createCard can make one.
        assertEquals(0, cards.cardCountForCapture(second))
    }

    @Test
    fun split_refusesTheOnlyCapture_andQueuesNothing() = runBlocking {
        val a = addCard("A")
        val only = cards.captureIdsForCard(a).single()
        assertFalse(repo.split(a, only))
        assertFalse(repo.split(a, "unknown"))
        assertTrue(queued.isEmpty())
        assertEquals(listOf(only), cards.captureIdsForCard(a))
    }

    @Test
    fun mergeThenSplit_roundTripsTheCapturesOfAMergedCard() = runBlocking {
        val a = addCard("A", transcript = "alpha")
        val b = addCard("B", transcript = "omega", at = day2)
        val bCapture = cards.captureIdsForCard(b).single()
        repo.merge(repo.previewMerge(a, b)!!)
        assertTrue(repo.split(a, bCapture))
        assertEquals(1, cards.captureIdsForCard(a).size)
        assertEquals(0, cards.cardCountForCapture(bCapture))
        assertTrue(consistent())
    }

    private companion object {
        const val MODEL = "device|test"
    }

    private fun tasks(id: String) = runBlocking { cards.tasksOf(id).map { it.text } }

    @Test
    fun merge_movesTheTasksAfterTheKeptOnes_keepsTheKeptKind_andUndoRestoresThem() = runBlocking {
        val a = addCard("Solaire")
        val b = addCard("Eolien", at = day2)
        repo.addTask(a, "a1")
        repo.addTask(a, "a2")
        val b1 = repo.addTask(b, "b1")!!
        repo.addTask(b, "b2")
        repo.setKind(a, CardKind.TODO)
        repo.setKind(b, CardKind.NOTE)
        repo.setEvent(b, 5_000, 9_000, false)
        val before = listOf(a, b).map { cards.getCard(it)!! }
        val tasksBefore = listOf(a, b).map { id -> cards.tasksOf(id) }

        val snapshot = repo.merge(repo.previewMerge(a, b)!!)!!

        assertEquals(listOf("a1", "a2", "b1", "b2"), tasks(a))
        assertEquals(listOf(0, 1, 2, 3), cards.tasksOf(a).map { it.position })
        assertEquals(b1.id, cards.tasksOf(a)[2].id)
        assertEquals(CardKind.TODO, cards.getCard(a)!!.kind)
        // The kept card had no event: it takes the absorbed card's.
        assertEquals(5_000L, cards.getCard(a)!!.eventStartAt)
        assertEquals(9_000L, cards.getCard(a)!!.eventEndAt)
        assertEquals(listOf(a), hits("b2"))
        assertTrue(consistent())

        assertTrue(repo.undoMerge(snapshot))
        assertEquals(tasksBefore, listOf(a, b).map { cards.tasksOf(it) })
        assertEquals(before.map { it.copy(updatedAt = 0) }, listOf(a, b).map { cards.getCard(it)!!.copy(updatedAt = 0) })
        assertEquals(listOf(b), hits("b2"))
        assertTrue(consistent())
    }

    @Test
    fun merge_keepsTheEventOfTheKeptCard() = runBlocking {
        val a = addCard("Solaire")
        val b = addCard("Eolien", at = day2)
        repo.setEvent(a, 1_000, null, true)
        repo.setEvent(b, 5_000, 9_000, false)

        repo.merge(repo.previewMerge(a, b)!!)!!

        val merged = cards.getCard(a)!!
        assertEquals(1_000L, merged.eventStartAt)
        assertTrue(merged.eventAllDay)
    }
}
