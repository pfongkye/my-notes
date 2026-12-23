package dev.pfongkye.ideas.data

/** One part of a search: a word matched as a prefix, or a quoted phrase matched word for word. */
data class QueryTerm(val words: List<String>, val phrase: Boolean)

/**
 * What the user typed, made safe for FTS4 MATCH. Words are folded (case, accents, ligatures) and
 * prefix matched, all parts must match (AND), a quoted phrase stays a phrase. Operators (OR, AND,
 * NOT, NEAR in capitals) and special characters are dropped, so no input can make MATCH throw.
 */
data class SearchQuery(val terms: List<QueryTerm>) {
    val isEmpty: Boolean get() = terms.isEmpty()

    /** The MATCH expression, or null when there is nothing to search for. */
    fun toMatch(): String? =
        if (terms.isEmpty()) null else terms.joinToString(" ") { if (it.phrase) "\"${it.words.joinToString(" ")}\"" else "${it.words.single()}*" }

    companion object {
        const val MAX_TERMS = 16
        private const val MAX_WORD_LENGTH = 64
        private val OPERATORS = setOf("OR", "AND", "NOT", "NEAR")
        private val ELIDED = setOf("l", "d", "j", "m", "t", "s", "n", "c", "qu", "jusqu", "lorsqu", "puisqu", "quoiqu")

        fun parse(raw: String): SearchQuery {
            val terms = mutableListOf<QueryTerm>()
            val outside = StringBuilder()

            fun flushOutside() {
                splitWords(outside.toString()).forEach { terms += QueryTerm(listOf(it), phrase = false) }
                outside.clear()
            }

            var i = 0
            while (i < raw.length) {
                val c = raw[i]
                if (c == '"') {
                    flushOutside()
                    val close = raw.indexOf('"', i + 1).let { if (it < 0) raw.length else it }
                    val words = splitWords(raw.substring(i + 1, close), dropOperators = false)
                    if (words.isNotEmpty()) terms += QueryTerm(words, phrase = true)
                    i = close + 1
                } else {
                    outside.append(c)
                    i++
                }
            }
            flushOutside()
            return SearchQuery(terms.take(MAX_TERMS))
        }

        private fun splitWords(text: String, dropOperators: Boolean = true): List<String> {
            val result = mutableListOf<String>()
            var start = -1
            fun end(at: Int) {
                val raw = text.substring(start, at)
                start = -1
                if (dropOperators && raw in OPERATORS) return
                // l'été, qu'il, d'abord: the elided article is not a word to search for. Only for the French
                // articles, and not in a quoted phrase, which must match the words as typed ("o'brien" stays).
                if (dropOperators && raw.lowercase() in ELIDED && at + 1 < text.length &&
                    (text[at] == '\'' || text[at] == '\u2019') && SearchText.isTokenChar(text[at + 1])
                ) {
                    return
                }
                val folded = SearchText.tokens(SearchText.fold(raw)).joinToString("")
                if (folded.isNotEmpty()) result += folded.take(MAX_WORD_LENGTH)
            }
            for (i in text.indices) {
                val word = SearchText.isTokenChar(text[i])
                if (word && start < 0) start = i
                if (!word && start >= 0) end(i)
            }
            if (start >= 0) end(text.length)
            return result
        }
    }
}
