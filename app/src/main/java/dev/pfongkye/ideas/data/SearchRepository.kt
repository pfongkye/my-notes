package dev.pfongkye.ideas.data

import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import dev.pfongkye.ideas.draw.DrawingFiles
import java.io.File

/** Optional narrowing of a search. Empty sets and null dates mean "no filter". All chosen tags must be on the card. */
data class SearchFilters(
    val statuses: Set<CardStatus> = emptySet(),
    val tagIds: Set<Long> = emptySet(),
    /** Where the card came from. A card matches when it has any of the chosen sources. */
    val sources: Set<SearchSource> = emptySet(),
    val from: Long? = null,
    val to: Long? = null,
)

/**
 * The source types of the filter. A drawing is stored as an IMAGE capture, so it is told from a photo by
 * the `.ink` strokes file next to its picture (no schema change, nothing to keep in sync).
 */
enum class SearchSource { VOICE, PHOTO, PDF, DRAWING, TEXT, MIXED }

/** A matching card. [matchedIn] is ordered from the most to the least important place. Without a query it is empty. */
data class SearchHit(
    val cardId: String,
    val createdAt: Long,
    val score: Int,
    val matchedIn: List<MatchField>,
)

/** Text around the first match, with the character ranges to highlight (indexes into [text]). */
data class SearchSnippet(val field: MatchField, val text: String, val highlights: List<IntRange>)

class SearchRepository(
    private val database: IdeasDatabase,
    private val dao: SearchDao,
    /** The app files directory, where media paths are relative to. Without it no picture counts as a drawing. */
    private val filesDir: File? = null,
) {
    fun observeTagCounts(): Flow<List<TagCount>> = dao.observeTagCounts()

    /**
     * Cards matching [rawQuery] and [filters], best first: title and tags, then summary, then body and
     * questions, then source text (transcript, image text, diagram); equal scores newest first. An empty
     * query (or one with nothing searchable) lists the cards that match the filters, newest first.
     */
    suspend fun search(rawQuery: String, filters: SearchFilters = SearchFilters()): List<SearchHit> {
        val query = SearchQuery.parse(rawQuery)
        val match = query.toMatch()
        val statuses = filters.statuses.map { it.name }
        val tagIds = filters.tagIds.toList()
        val anyStatus = if (statuses.isEmpty()) 1 else 0
        val from = filters.from ?: Long.MIN_VALUE
        val to = filters.to ?: Long.MAX_VALUE
        if (match == null) {
            val rows = dao.filterOnly(anyStatus, statuses, tagIds.size, tagIds, from, to)
            val allowed = allowedBySource(filters.sources) ?: return rows.map { SearchHit(it.cardId, it.createdAt, 0, emptyList()) }
            return rows.filter { it.cardId in allowed }.map { SearchHit(it.cardId, it.createdAt, 0, emptyList()) }
        }
        val rows = dao.search(match, anyStatus, statuses, tagIds.size, tagIds, from, to)
        val allowed = allowedBySource(filters.sources)
        return rows.filter { allowed == null || it.cardId in allowed }.map { rank(it, query) }.sortedWith(compareByDescending<SearchHit> { it.score }.thenByDescending { it.createdAt }.thenBy { it.cardId })
    }

    /** Ids of the cards that have one of [sources], or null when no source is chosen. */
    private suspend fun allowedBySource(sources: Set<SearchSource>): Set<String>? {
        if (sources.isEmpty()) return null
        val rows = dao.sourceRows()
        return withContext(Dispatchers.IO) {
            val drawing = HashMap<String, Boolean>()
            rows.filter { it.imagePath != null }.forEach { drawing.getOrPut(it.imagePath!!) { isDrawing(it.imagePath) } }
            rows.filter { row ->
                val image = row.imagePath
                val isDrawing = image != null && drawing[image] == true
                sources.any { source ->
                    when (source) {
                        SearchSource.VOICE -> row.type == CaptureType.VOICE.name
                        SearchSource.PDF -> row.type == CaptureType.PDF.name
                        SearchSource.TEXT -> row.type == CaptureType.TEXT.name
                        SearchSource.MIXED -> row.type == CaptureType.MIXED.name
                        SearchSource.PHOTO -> row.type == CaptureType.IMAGE.name && !isDrawing
                        SearchSource.DRAWING -> isDrawing
                    }
                }
            }.mapTo(HashSet()) { it.cardId }
        }
    }

    private fun isDrawing(relativePath: String): Boolean {
        val dir = filesDir ?: return false
        return DrawingFiles.strokesOf(File(dir, relativePath)) != null
    }

    private fun rank(row: SearchRow, query: SearchQuery): SearchHit {
        val columns = listOf(
            Column(MatchField.TITLE, row.title, 10),
            Column(MatchField.TAG, row.tags, 8),
            Column(MatchField.NOTE, row.summary, 5),
            Column(MatchField.NOTE, row.body, 3),
            Column(MatchField.NOTE, row.questions, 3),
            Column(MatchField.TRANSCRIPT, row.transcript, 1),
            Column(MatchField.IMAGE_TEXT, row.imageText, 1),
            Column(MatchField.DIAGRAM, row.diagram, 1),
        ).map { it to SearchMatcher.tokens(it.text) }
        var score = 0
        val best = HashMap<MatchField, Int>()
        for (term in query.terms) {
            var top = 0
            for ((column, tokens) in columns) {
                if (SearchMatcher.matches(term, tokens)) {
                    top = maxOf(top, column.weight)
                    best.merge(column.field, column.weight, ::maxOf)
                }
            }
            score += top
        }
        val fields = best.entries.sortedByDescending { it.value }.map { it.key }
        return SearchHit(row.cardId, row.createdAt, score, fields)
    }

    private class Column(val field: MatchField, val text: String, val weight: Int)

    /**
     * The text around the first match in the most important field of [hit], from the original text so
     * accents and case are kept. Null for a hit without a query or when the card is gone.
     */
    suspend fun snippet(hit: SearchHit, rawQuery: String): SearchSnippet? {
        val query = SearchQuery.parse(rawQuery)
        if (query.isEmpty) return null
        val sources = database.cardDao().sourcesOf(hit.cardId) ?: return null
        for (field in hit.matchedIn) {
            val originals = when (field) {
                MatchField.TITLE -> listOf(sources.title)
                MatchField.TAG -> listOf(sources.tags.joinToString(", "))
                MatchField.NOTE -> listOf(sources.summary, sources.body, sources.questions.joinToString("\n"))
                MatchField.TRANSCRIPT -> listOf(sources.transcript)
                MatchField.IMAGE_TEXT -> listOf(sources.imageText)
                MatchField.DIAGRAM -> listOf(sources.diagram)
            }
            for (original in originals) {
                SearchMatcher.snippet(SearchText.plain(original), query)?.let { (text, ranges) -> return SearchSnippet(field, text, ranges) }
            }
        }
        return null
    }

    /** Indexes every card again from the tables. Used after a restore or when the check finds a difference. */
    suspend fun rebuildIndex(): Int = withContext(Dispatchers.IO) {
        database.withTransaction { SearchIndexSql.rebuild(database.openHelper.writableDatabase) }
    }

    /** Rebuilds the index when it does not match the cards. Returns true when it had to rebuild. */
    suspend fun ensureConsistentIndex(): Boolean = withContext(Dispatchers.IO) {
        if (SearchIndexSql.isConsistent(database.openHelper.writableDatabase)) return@withContext false
        rebuildIndex()
        true
    }
}

/** Matching of folded text in Kotlin, to rank hits and to find the text to show. */
internal object SearchMatcher {
    fun tokens(foldedText: String): List<String> = SearchText.tokens(foldedText)

    fun matches(term: QueryTerm, tokens: List<String>): Boolean {
        if (term.phrase) return phraseAt(term.words, tokens) >= 0
        val word = term.words.single()
        return tokens.any { it.startsWith(word) }
    }

    private fun phraseAt(words: List<String>, tokens: List<String>, from: Int = 0): Int {
        var i = from
        while (i + words.size <= tokens.size) {
            if (words.indices.all { tokens[i + it] == words[it] }) return i
            i++
        }
        return -1
    }

    /**
     * A window of [plain] text around the first match, with ellipses where it is cut, and the ranges of
     * every matching word in the window. Offsets are mapped back from the folded text, so a match on
     * "ecole" highlights "école" and "oeuvre" highlights "œuvre" in full.
     */
    fun snippet(plain: String, query: SearchQuery, radius: Int = 60): Pair<String, List<IntRange>>? {
        val folded = SearchText.foldWithMap(plain)
        val words = wordSpans(folded.text)
        val hits = BooleanArray(words.size)
        for (term in query.terms) {
            val tokens = words.map { folded.text.substring(it.first, it.last + 1) }
            if (term.phrase) {
                var at = phraseAt(term.words, tokens)
                while (at >= 0) {
                    for (k in term.words.indices) hits[at + k] = true
                    at = phraseAt(term.words, tokens, at + 1)
                }
            } else {
                tokens.forEachIndexed { i, token -> if (token.startsWith(term.words.single())) hits[i] = true }
            }
        }
        val first = hits.indexOfFirst { it }
        if (first < 0) return null
        val firstStart = folded.originalRange(words[first].first, words[first].last + 1).first
        var start = maxOf(0, firstStart - radius)
        if (start > 0) {
            val space = plain.indexOf(' ', start)
            if (space in 0 until firstStart) start = space + 1 else start = firstStart
        }
        var end = minOf(plain.length, firstStart + radius * 2)
        if (end < plain.length) {
            val space = plain.lastIndexOf(' ', end)
            if (space > firstStart) end = space
        }
        val prefix = if (start > 0) "\u2026" else ""
        val suffix = if (end < plain.length) "\u2026" else ""
        val ranges = words.indices.filter { hits[it] }.mapNotNull { i ->
            val range = folded.originalRange(words[i].first, words[i].last + 1)
            if (range.first >= start && range.last < end) (range.first - start + prefix.length)..(range.last - start + prefix.length) else null
        }
        return (prefix + plain.substring(start, end) + suffix) to ranges
    }

    /** Index ranges of the words (letter and digit runs) of [text]. */
    private fun wordSpans(text: String): List<IntRange> {
        val spans = mutableListOf<IntRange>()
        var start = -1
        for (i in text.indices) {
            val word = Character.isLetterOrDigit(text[i])
            if (word && start < 0) start = i
            if (!word && start >= 0) {
                spans += start until i
                start = -1
            }
        }
        if (start >= 0) spans += start until text.length
        return spans
    }
}
