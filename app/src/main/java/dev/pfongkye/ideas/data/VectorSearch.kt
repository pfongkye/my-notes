package dev.pfongkye.ideas.data

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue

/** The numbers that decide what semantic search shows. All of them are meant to be tuned in one place. */
object SemanticTuning {
    /**
     * Cosine similarity below which a card found only by meaning is hidden. Vectors are normalised, so this is the
     * dot product. How it was chosen: for the models of this app (EmbeddingGemma, text-embedding-3, Gemini embedding)
     * the vendors and the MTEB scores put unrelated sentences at about 0.0 to 0.3 and paraphrases at 0.5 and above, so
     * 0.35 sits just above the noise. It could not be checked on a real model here (none runs in the build
     * environment): after a device test, raise it if unrelated cards show up, lower it if paraphrases are missing.
     */
    const val MIN_SIMILARITY = 0.35f

    /**
     * Cosine similarity above which another card is suggested as a related idea, higher than [MIN_SIMILARITY]: two
     * cards are long texts, so even loosely related ones score above the query threshold, and a short list of close
     * cards is more useful than a long one. Not tuned on a real model (none runs in the build environment): raise it
     * if unrelated cards are suggested, lower it if related ones are missing.
     */
    const val RELATED_MIN_SIMILARITY = 0.6f

    /** Shortest query (trimmed) that is embedded. A shorter one stays on keywords, so one or two typed letters are never sent to a provider. */
    const val MIN_QUERY_CHARS = 3

    /** Most related ideas shown on a card. */
    const val MAX_RELATED = 5

    /** Most cards taken from the semantic side before fusion, after the threshold. */
    const val MAX_SEMANTIC_HITS = 50

    /** Reciprocal rank fusion constant. 60 is the value of the original paper (Cormack et al., 2009) and what most search engines use. */
    const val RRF_K = 60

    /** Time after the last keystroke before the query is sent to be embedded, for the device and for a provider (a paid, slower call). */
    const val DEVICE_DELAY_MS = 400L
    const val CLOUD_DELAY_MS = 900L
}

class ScoredCard(val cardId: String, val score: Float)

/** Pure functions of semantic search: no Android, no database, so they are fast to test. */
object VectorSearch {
    /** Dot product of [query] with a stored vector (little endian float32 [bytes]), read without making an array. 0 when the sizes differ. */
    fun dot(query: FloatArray, bytes: ByteArray): Float {
        if (bytes.size != query.size * Float.SIZE_BYTES) return 0f
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var sum = 0f
        for (i in query.indices) sum += query[i] * buffer.getFloat(i * Float.SIZE_BYTES)
        return sum
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var sum = 0f
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }

    /**
     * The [k] best of [items] with a score of at least [minScore], best first, using a min-heap of size [k]: memory
     * stays at k whatever the library size. Equal scores are ordered by card id so the result is stable.
     */
    fun topK(k: Int, minScore: Float, items: Sequence<ScoredCard>): List<ScoredCard> {
        if (k <= 0) return emptyList()
        val worstFirst = compareBy<ScoredCard> { it.score }.thenByDescending { it.cardId }
        val heap = PriorityQueue(k + 1, worstFirst)
        for (item in items) {
            if (item.score < minScore || item.score.isNaN()) continue
            if (heap.size < k) {
                heap.add(item)
            } else if (worstFirst.compare(item, heap.peek()!!) > 0) {
                heap.poll()
                heap.add(item)
            }
        }
        return heap.sortedWith(worstFirst.reversed())
    }

    /**
     * Cards of [vectors] ranked by cosine similarity to [query] (normalised here, so any length works), restricted to
     * [allowed] when it is not null (the filters), at least [minScore], at most [k].
     */
    fun nearest(
        query: FloatArray,
        vectors: Sequence<EmbeddingVector>,
        allowed: Set<String>?,
        k: Int = SemanticTuning.MAX_SEMANTIC_HITS,
        minScore: Float = SemanticTuning.MIN_SIMILARITY,
    ): List<ScoredCard> {
        val unit = normalised(query) ?: return emptyList()
        return topK(
            k, minScore,
            vectors.filter { (allowed == null || it.cardId in allowed) && it.dim == unit.size }
                .map { ScoredCard(it.cardId, dot(unit, it.vector)) },
        )
    }

    fun normalised(vector: FloatArray): FloatArray? {
        var sum = 0.0
        for (v in vector) {
            if (!v.isFinite()) return null
            sum += v.toDouble() * v
        }
        if (vector.isEmpty() || sum <= 0.0) return null
        val norm = Math.sqrt(sum)
        return FloatArray(vector.size) { (vector[it] / norm).toFloat() }
    }

    /**
     * Reciprocal rank fusion: a card scores the sum of 1 / (k + rank) over the lists that hold it (rank from 1), so a
     * card high in both lists wins and the raw scores of the lists (BM25-like points against cosine) never have to be
     * compared. Best first; equal scores keep the order of the first list that has the card, so the keyword order wins ties.
     */
    fun fuse(rankings: List<List<String>>, k: Int = SemanticTuning.RRF_K): List<String> {
        val scores = LinkedHashMap<String, Double>()
        for (list in rankings) {
            list.distinct().forEachIndexed { index, id -> scores.merge(id, 1.0 / (k + index + 1), Double::plus) }
        }
        return scores.entries.sortedByDescending { it.value }.map { it.key }
    }
}
