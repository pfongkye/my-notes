package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.AnswerSource

/**
 * Finds the cards a question may be answered from, best first. A question is not a keyword query (all words must match
 * there), so each significant word is searched on its own and a card ranks by how many of them it has. When search by meaning
 * is ready its ranking is fused in, as in the search field. Reads cards only: nothing here is sent anywhere.
 */
class AnswerRetriever(
    private val keyword: suspend (String) -> List<SearchHit>,
    /** The fused ranking for the whole [question], or null when meaning is not available. */
    private val semantic: suspend (question: String, keyword: List<SearchHit>) -> List<SearchHit>?,
    private val load: suspend (String) -> AnswerSource?,
) {
    suspend fun retrieve(question: String, limit: Int): List<AnswerSource> {
        val words = significantWords(question)
        val counts = LinkedHashMap<String, Int>()
        val hits = HashMap<String, SearchHit>()
        for (word in words) {
            for (hit in keyword(word)) {
                counts[hit.cardId] = (counts[hit.cardId] ?: 0) + 1
                hits.putIfAbsent(hit.cardId, hit)
            }
        }
        val byWords = counts.keys.sortedWith(compareByDescending<String> { counts.getValue(it) }.thenByDescending { hits.getValue(it).createdAt }.thenBy { it })
            .map { hits.getValue(it) }
        val ranked = semantic(question, byWords) ?: byWords
        val out = ArrayList<AnswerSource>(limit)
        for (hit in ranked) {
            if (out.size >= limit) break
            load(hit.cardId)?.let { out += it }
        }
        return out
    }

    companion object {
        const val MAX_WORDS = 8
        const val MIN_WORD = 4

        /** The words worth searching: folded, at least [MIN_WORD] letters (so "le", "est", "mes" are left out), at most [MAX_WORDS]. */
        fun significantWords(question: String): List<String> =
            SearchQuery.parse(question).terms.filter { !it.phrase }.map { it.words.single() }.filter { it.length >= MIN_WORD }.distinct().take(MAX_WORDS)

        /** A card as the model reads it: summary then body. Source transcripts are left out, the card is what the user kept. */
        fun sourceOf(card: CardEntity): AnswerSource {
            val text = buildString {
                if (card.summary.isNotBlank()) append(card.summary.trim()).append("\n\n")
                append(card.bodyMd.trim())
            }.trim()
            return AnswerSource(card.id, card.title.trim(), text)
        }
    }
}
