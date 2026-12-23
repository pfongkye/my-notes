package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Search by meaning added to the keyword search. Embeds the query with the step's client (a cloud client goes through
 * `CloudGateway`, so N4 holds), compares it with the stored vectors of the current model in Kotlin, and fuses the
 * two rankings. Everything returns null instead of failing when meaning is not available (no model, no key, privacy
 * switch, no vectors yet, a network error), so the caller stays on the keyword results.
 */
class SemanticSearch(
    private val search: SearchRepository,
    private val embeddings: EmbeddingDao,
    private val readiness: () -> EmbeddingReadiness,
    private val modelId: () -> String?,
    private val client: () -> EmbeddingClient,
    private val minSimilarity: Float = SemanticTuning.MIN_SIMILARITY,
    private val maxHits: Int = SemanticTuning.MAX_SEMANTIC_HITS,
) {
    @Volatile private var lastQuery: Triple<String, String, FloatArray>? = null

    /** True when the settings allow embedding the query. Costs nothing and sends nothing. */
    fun isReady(): Boolean = readiness() == EmbeddingReadiness.READY && modelId() != null

    /**
     * [keyword] (best first, already filtered) fused with the cards close in meaning to [query] that pass [filters].
     * Null when meaning is not available. Cards found only by meaning have [SearchHit.bySense] set.
     */
    suspend fun fuse(query: String, filters: SearchFilters, keyword: List<SearchHit>): List<SearchHit>? {
        if (!isReady() || query.trim().length < SemanticTuning.MIN_QUERY_CHARS) return null
        val model = modelId() ?: return null
        val vectors = embeddings.vectors(model)
        if (vectors.isEmpty()) return null
        val queryVector = try {
            vectorOf(query, model)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        } ?: return null
        val candidates = search.candidates(filters)
        val near = withContext(Dispatchers.Default) {
            VectorSearch.nearest(queryVector, vectors.asSequence(), candidates.keys, maxHits, minSimilarity)
        }
        val byId = keyword.associateBy { it.cardId }
        val fused = VectorSearch.fuse(listOf(keyword.map { it.cardId }, near.map { it.cardId }))
        return fused.mapNotNull { id ->
            byId[id] ?: candidates[id]?.let { SearchHit(id, it, 0, emptyList(), bySense = true) }
        }
    }

    /** The vector of the last query is kept, so a filter change or an edit does not embed (and pay for) the same text again. */
    private suspend fun vectorOf(query: String, model: String): FloatArray? {
        val text = query.trim()
        lastQuery?.let { (q, m, v) -> if (q == text && m == model) return v }
        val vector = client().embed(listOf(text)).vectors.firstOrNull() ?: return null
        lastQuery = Triple(text, model, vector)
        return vector
    }
}
