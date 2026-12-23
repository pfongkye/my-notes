package dev.pfongkye.ideas.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.embedding.VectorCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * A stand-in for a model: each group of words is one axis, so a paraphrase ("bicyclette" for "velo", "holiday" for
 * "voyage") lands near the same cards without sharing a word. Text with no known word goes to the last axis.
 */
private class ConceptEmbedder : EmbeddingClient {
    var calls = 0
    var failure: Exception? = null

    override suspend fun embed(texts: List<String>): EmbeddingResult {
        calls++
        failure?.let { throw it }
        return EmbeddingResult(texts.map(::vector), null)
    }

    companion object {
        val CONCEPTS = listOf(
            setOf("velo", "bicyclette", "bicycle", "bike", "cycling", "pedaler", "cyclisme", "chambre"),
            setOf("recette", "cuisine", "gateau", "recipe", "cake", "bake", "baking", "dessert"),
            setOf("budget", "argent", "money", "savings", "epargne", "depenses", "spending"),
            setOf("voyage", "trip", "vacances", "holiday", "lisbonne", "lisbon", "travel"),
        )

        fun vector(text: String): FloatArray {
            val words = SearchText.tokens(SearchText.fold(text))
            val v = FloatArray(CONCEPTS.size + 1)
            for (w in words) CONCEPTS.forEachIndexed { i, group -> if (w in group) v[i] += 1f }
            if (v.all { it == 0f }) v[CONCEPTS.size] = 1f
            return v
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SemanticSearchTest {
    private lateinit var db: IdeasDatabase
    private lateinit var search: SearchRepository
    private val embedder = ConceptEmbedder()
    private var readiness = EmbeddingReadiness.READY
    private var model: String? = "test|m1"
    private lateinit var semantic: SemanticSearch
    private var nextId = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        search = SearchRepository(db, db.searchDao())
        semantic = SemanticSearch(search, db.embeddingDao(), { readiness }, { model }, { embedder })
    }

    @After
    fun tearDown() = db.close()

    /** A card with its vector for "title summary". Returns its id. */
    private fun addCard(
        title: String,
        summary: String = "",
        at: Long = 1,
        status: CardStatus = CardStatus.INBOX,
        tags: List<String> = emptyList(),
        type: CaptureType = CaptureType.VOICE,
        embed: Boolean = true,
        modelId: String = "test|m1",
    ): String = runBlocking {
        val capture = "cap${nextId++}"
        db.captureDao().insertCapture(CaptureEntity(capture, type, at, at, CaptureStatus.PROCESSING, null))
        val id = "card${nextId++}"
        assertTrue(db.cardDao().insertDraftAsCard(CardEntity(id, title, summary, "", status, at, at, "", "v1"), capture, tags, emptyList()))
        if (embed) {
            val bytes = VectorCodec.encode(ConceptEmbedder.vector("$title $summary"))!!
            db.embeddingDao().putAll(listOf(EmbeddingEntity(id, modelId, ConceptEmbedder.CONCEPTS.size + 1, bytes, "h", at)))
        }
        id
    }

    private fun run(query: String, filters: SearchFilters = SearchFilters()): List<SearchHit>? = runBlocking {
        semantic.fuse(query, filters, search.search(query, filters))
    }

    private fun ids(query: String, filters: SearchFilters = SearchFilters()) = run(query, filters)!!.map { it.cardId }

    @Test
    fun frenchParaphraseIsFoundByMeaningAndLabelled() {
        val bike = addCard("Réparer mon vélo", "Changer la chambre à air")
        addCard("Recette du gâteau", "Gâteau au yaourt")
        val hits = run("bicyclette")!!
        assertEquals(listOf(bike), hits.map { it.cardId })
        assertTrue(hits.single().bySense)
    }

    @Test
    fun englishParaphraseIsFoundByMeaning() {
        val trip = addCard("Trip to Lisbon", "Book the flights")
        addCard("Budget review", "Monthly spending")
        val hits = run("holiday")!!
        assertEquals(listOf(trip), hits.map { it.cardId })
        assertTrue(hits.single().bySense)
    }

    @Test
    fun aCardFoundByBothKeepsItsKeywordDataAndIsNotLabelled() {
        val bike = addCard("Réparer mon vélo")
        val cycling = addCard("Cycling route in the Alps")
        addCard("Recette du gâteau")
        val hits = run("velo")!!
        assertEquals(setOf(bike, cycling), hits.map { it.cardId }.toSet())
        val keywordHit = hits.first { it.cardId == bike }
        assertFalse(keywordHit.bySense)
        assertTrue(keywordHit.matchedIn.isNotEmpty())
        assertTrue(hits.first { it.cardId == cycling }.bySense)
        assertEquals("keyword match ranks before the card found only by meaning", bike, hits.first().cardId)
    }

    @Test
    fun keywordHitsStayEvenWhenTheirVectorIsWeak() {
        val odd = addCard("velo", "zzz", embed = false)
        addCard("Budget du mois")
        val hits = run("velo")!!
        assertEquals(listOf(odd), hits.map { it.cardId })
        assertFalse(hits.single().bySense)
    }

    @Test
    fun weakMatchesAreHiddenByTheThreshold() {
        addCard("Réparer mon vélo")
        addCard("Budget du mois")
        assertTrue(ids("recette").isEmpty())
        // A query with no known concept is far from every card.
        assertTrue(ids("xyzzy").isEmpty())
    }

    @Test
    fun theThresholdIsAnArgumentSoItCanBeTuned() = runBlocking {
        val bike = addCard("Réparer mon vélo")
        // "velo recette" is half way between the bike and the cooking axes: cosine 0.707 with the bike card.
        val strict = SemanticSearch(search, db.embeddingDao(), { readiness }, { model }, { embedder }, minSimilarity = 0.9f)
        val loose = SemanticSearch(search, db.embeddingDao(), { readiness }, { model }, { embedder }, minSimilarity = 0.5f)
        assertTrue(strict.fuse("bicyclette recette", SearchFilters(), emptyList())!!.isEmpty())
        assertEquals(listOf(bike), loose.fuse("bicyclette recette", SearchFilters(), emptyList())!!.map { it.cardId })
    }

    @Test
    fun filtersApplyToCardsFoundByMeaning() {
        val inbox = addCard("Cycling tips", status = CardStatus.INBOX, at = 1_000, tags = listOf("sport"), type = CaptureType.VOICE)
        val done = addCard("Mon vélo neuf", status = CardStatus.KEPT, at = 5_000, tags = listOf("achat"), type = CaptureType.PDF)
        assertEquals(setOf(inbox, done), ids("bicyclette").toSet())
        assertEquals(listOf(done), ids("bicyclette", SearchFilters(statuses = setOf(CardStatus.KEPT))))
        assertEquals(listOf(inbox), ids("bicyclette", SearchFilters(sources = setOf(SearchSource.VOICE))))
        assertEquals(listOf(done), ids("bicyclette", SearchFilters(from = 2_000)))
        assertEquals(listOf(inbox), ids("bicyclette", SearchFilters(to = 2_000)))
        val sportTag = runBlocking { db.searchDao().observeTagCounts().first().first { it.name == "sport" }.id }
        assertEquals(listOf(inbox), ids("bicyclette", SearchFilters(tagIds = setOf(sportTag))))
        assertTrue(ids("bicyclette", SearchFilters(statuses = setOf(CardStatus.ARCHIVED))).isEmpty())
    }

    @Test
    fun noRankingFromAnotherModelOrFromCardsWithoutAVector() {
        addCard("Réparer mon vélo", modelId = "other|m0")
        addCard("Cycling", embed = false)
        // No vector of the current model at all: meaning is not available (backfill not done).
        assertNull(run("bicyclette"))
    }

    @Test
    fun unavailableWhenNotReadyOrNoModelAndNothingIsEmbedded() {
        addCard("Réparer mon vélo")
        for (state in EmbeddingReadiness.entries.filter { it != EmbeddingReadiness.READY }) {
            readiness = state
            assertFalse(semantic.isReady())
            assertNull(run("bicyclette"))
        }
        assertEquals(0, embedder.calls)
        readiness = EmbeddingReadiness.READY
        model = null
        assertNull(run("bicyclette"))
        assertEquals(0, embedder.calls)
    }

    @Test
    fun aFailingProviderLeavesTheKeywordResults() {
        addCard("Réparer mon vélo")
        embedder.failure = IOException("offline")
        assertNull(run("bicyclette"))
    }

    @Test
    fun theQueryVectorIsReusedForTheSameQueryAndModel() {
        addCard("Réparer mon vélo")
        run("bicyclette")
        run("bicyclette", SearchFilters(statuses = setOf(CardStatus.INBOX)))
        assertEquals(1, embedder.calls)
        run("holiday")
        assertEquals(2, embedder.calls)
    }
}
