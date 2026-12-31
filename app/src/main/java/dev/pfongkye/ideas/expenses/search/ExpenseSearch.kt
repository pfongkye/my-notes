package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SearchText
import dev.pfongkye.ideas.data.SemanticTuning
import dev.pfongkye.ideas.data.VectorSearch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Limits of the search. All null (and no category) means no filter. [categoryIds] empty means every category; otherwise a document must be in one of them. Days are epoch days, amounts are minor units, both ends included. */
data class ExpenseSearchFilter(
    val fromDay: Long? = null,
    val toDay: Long? = null,
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
    val categoryIds: Set<Long> = emptySet(),
) {
    fun accepts(doc: ExpenseDoc): Boolean =
        (fromDay == null || doc.dateDay >= fromDay) &&
            (toDay == null || doc.dateDay <= toDay) &&
            (minAmountMinor == null || doc.amountMinor >= minAmountMinor) &&
            (maxAmountMinor == null || doc.amountMinor <= maxAmountMinor) &&
            (categoryIds.isEmpty() || (doc.categoryId != null && doc.categoryId in categoryIds))
}

/** Why a hit is in the list: its words ([KEYWORD]), its meaning ([MEANING]) or both. */
enum class MatchReason { KEYWORD, MEANING, BOTH }

/** What the search could do. Everything but [HYBRID] is the keyword list alone, with the reason meaning was not used. */
enum class SearchMode {
    HYBRID,

    /** Search by meaning is off or not ready (no choice, no model, no key, privacy switch). */
    KEYWORD_ONLY_OFF,

    /** A cloud provider embeds, and the user did not allow expense data for it: nothing is embedded or sent. */
    KEYWORD_NEEDS_CLOUD_CONSENT,

    /** No vector of the current model yet: the index is being built. */
    KEYWORD_ONLY_BUILDING,

    /** The query could not be embedded (network, key, quota). */
    KEYWORD_ONLY_ERROR,

    /** The query is shorter than [SemanticTuning.MIN_QUERY_CHARS]. */
    KEYWORD_ONLY_SHORT,
}

class ExpenseSearchHit(
    val kind: EmbeddingKind,
    val id: Long,
    val title: String,
    /** The text the hit was read from: the line to show under the title. */
    val text: String,
    val dateDay: Long,
    val amountMinor: Long,
    val currency: String,
    /** The expense a tap opens, null for a bank draft. */
    val openExpenseId: Long?,
    val why: MatchReason,
)

/** [indexed] and [total] are the documents with a vector of the current model and all documents, 0 when there is no model. */
class ExpenseSearchResult(
    val hits: List<ExpenseSearchHit>,
    val mode: SearchMode,
    val indexed: Int = 0,
    val total: Int = 0,
)

/**
 * Hybrid search over expenses, receipt products and pending bank drafts. The keyword list (every word of the query
 * found in the text, accents and case ignored) and the list of documents close in meaning to the query are merged with
 * reciprocal rank fusion, like the card search. Filters apply to both lists. Meaning is never required: when it cannot
 * be used, the keyword hits come back with the [SearchMode] that says why, and the search does not throw.
 *
 * Privacy: the query is embedded only when [readiness] is READY and, for a cloud provider, the user allowed expense
 * data for it ([cloudAllowed]). Otherwise [client] is never called.
 */
class ExpenseSearch(
    private val database: IdeasDatabase,
    private val readiness: () -> EmbeddingReadiness,
    private val modelId: () -> String?,
    private val client: () -> EmbeddingClient,
    private val cloudAllowed: () -> Boolean,
    private val isCloud: () -> Boolean,
    private val minSimilarity: Float = SemanticTuning.MIN_SIMILARITY,
    private val maxSemanticHits: Int = SemanticTuning.MAX_SEMANTIC_HITS,
) {
    @Volatile private var lastQuery: Triple<String, String, FloatArray>? = null

    /** How many documents have a vector of the current model, and how many there are. 0 and 0 without a model. */
    suspend fun indexStatus(): Pair<Int, Int> {
        val model = modelId() ?: return 0 to 0
        val dao = database.expenseEmbeddingDao()
        return dao.countDone(model) to dao.countSources()
    }

    /**
     * With [meaning] false the query is not embedded: the keyword hits come back at once, with [SearchMode.HYBRID] when
     * meaning could be added by a second call (so the screen can show the keyword list first and a progress mark).
     */
    suspend fun search(query: String, filter: ExpenseSearchFilter = ExpenseSearchFilter(), meaning: Boolean = true): ExpenseSearchResult {
        val docs = ExpenseSearchDocs.load(database).filter(filter::accepts)
        val keyword = keywordHits(query, docs)
        val model = modelId()
        if (readiness() != EmbeddingReadiness.READY || model == null) return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.KEYWORD_ONLY_OFF)
        if (isCloud() && !cloudAllowed()) {
            return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT)
        }
        if (query.trim().length < SemanticTuning.MIN_QUERY_CHARS) {
            return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.KEYWORD_ONLY_SHORT)
        }
        val dao = database.expenseEmbeddingDao()
        val vectors = dao.vectors(model)
        if (vectors.isEmpty()) {
            return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.KEYWORD_ONLY_BUILDING, dao.countDone(model), dao.countSources())
        }
        if (!meaning) return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.HYBRID, dao.countDone(model), dao.countSources())
        val queryVector = try {
            vectorOf(query, model)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return ExpenseSearchResult(asHits(keyword, emptyList(), docs), SearchMode.KEYWORD_ONLY_ERROR)
        val allowed = docs.mapTo(HashSet()) { it.key }
        val near = withContext(Dispatchers.Default) {
            VectorSearch.nearest(queryVector, vectors.asSequence(), allowed, maxSemanticHits, minSimilarity)
        }.map { it.cardId }
        return ExpenseSearchResult(asHits(keyword, near, docs), SearchMode.HYBRID, dao.countDone(model), dao.countSources())
    }

    private fun asHits(keyword: List<ExpenseDoc>, semantic: List<String>, docs: List<ExpenseDoc>): List<ExpenseSearchHit> {
        val byKey = docs.associateBy { it.key }
        val keywordKeys = keyword.map { it.key }
        val keywordSet = keywordKeys.toSet()
        val semanticSet = semantic.toSet()
        return VectorSearch.fuse(listOf(keywordKeys, semantic)).take(MAX_HITS).mapNotNull { key ->
            val doc = byKey[key] ?: return@mapNotNull null
            val why = when {
                key in keywordSet && key in semanticSet -> MatchReason.BOTH
                key in semanticSet -> MatchReason.MEANING
                else -> MatchReason.KEYWORD
            }
            ExpenseSearchHit(doc.kind, doc.id, doc.title, doc.text, doc.dateDay, doc.amountMinor, doc.currency, doc.openExpenseId, why)
        }
    }

    /**
     * The documents whose text holds every word of [query] (as the start of a word or inside one), the ones with more
     * query words in the title first, then the most recent. An empty query matches nothing.
     */
    private fun keywordHits(query: String, docs: List<ExpenseDoc>): List<ExpenseDoc> {
        val words = SearchText.tokens(SearchText.fold(query))
        if (words.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<ExpenseDoc, Int>>()
        for (doc in docs) {
            val textWords = SearchText.tokens(SearchText.fold(doc.text))
            if (!words.all { w -> textWords.any { it.contains(w) } }) continue
            val titleWords = SearchText.tokens(SearchText.fold(doc.title))
            scored += doc to words.count { w -> titleWords.any { it.contains(w) } }
        }
        return scored.sortedWith(compareByDescending<Pair<ExpenseDoc, Int>> { it.second }.thenByDescending { it.first.dateDay }).map { it.first }
    }

    /** The vector of the last query is kept, so a filter change does not embed (and pay for) the same text again. */
    private suspend fun vectorOf(query: String, model: String): FloatArray? {
        val text = query.trim()
        lastQuery?.let { (q, m, v) -> if (q == text && m == model) return v }
        val vector = client().embed(listOf(text)).vectors.firstOrNull() ?: return null
        lastQuery = Triple(text, model, vector)
        return vector
    }

    companion object {
        /** Most hits returned. */
        const val MAX_HITS = 200
    }
}
