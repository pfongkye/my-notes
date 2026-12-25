package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.SearchFilters
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchQuery
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import dev.pfongkye.ideas.data.SemanticTuning
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The date choices of the filter. Relative ones are resolved when the search runs, so "today" stays today. */
enum class DatePreset { ANY, TODAY, DAYS_7, DAYS_30, THIS_YEAR, CUSTOM }

/** The filters as the user set them. [customFrom] and [customTo] are UTC midnights from the date picker, used with [DatePreset.CUSTOM]. */
data class FilterState(
    val statuses: Set<CardStatus> = emptySet(),
    val tagIds: Set<Long> = emptySet(),
    val sources: Set<SearchSource> = emptySet(),
    val date: DatePreset = DatePreset.ANY,
    val customFrom: Long? = null,
    val customTo: Long? = null,
    /** Also list archived and completed cards, which are left out by default. */
    val includeHidden: Boolean = false,
) {
    /** A custom date without any date filters nothing, so it counts as no date. */
    private val dateOn: Boolean get() = date != DatePreset.ANY && (date != DatePreset.CUSTOM || customFrom != null || customTo != null)

    val any: Boolean get() = statuses.isNotEmpty() || tagIds.isNotEmpty() || sources.isNotEmpty() || dateOn || includeHidden

    /** The repository filters. [now] and [zone] resolve "today", "7 days" and "this year". */
    fun toFilters(now: Long, zone: ZoneId): SearchFilters {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        fun start(day: LocalDate) = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val (from, to) = when (date) {
            DatePreset.ANY -> null to null
            DatePreset.TODAY -> start(today) to null
            DatePreset.DAYS_7 -> start(today.minusDays(6)) to null
            DatePreset.DAYS_30 -> start(today.minusDays(29)) to null
            DatePreset.THIS_YEAR -> start(today.withDayOfYear(1)) to null
            DatePreset.CUSTOM -> {
                // The picker gives UTC midnights; the card dates are local, so use the same calendar day in the local zone.
                val first = customFrom?.let { start(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate()) }
                val last = customTo?.let { start(Instant.ofEpochMilli(it).atZone(ZoneId.of("UTC")).toLocalDate().plusDays(1)) - 1 }
                first to last
            }
        }
        return SearchFilters(statuses, tagIds, sources, from, to, includeHidden)
    }
}

/** A found card with the text to show under its title. [snippet] is null without a query or past the first [SearchController.SNIPPET_LIMIT] hits. */
data class SearchResult(val hit: SearchHit, val snippet: SearchSnippet?)

/** Where search by meaning stands for the shown results. The keyword results are always there first. */
enum class SemanticPhase {
    /** No query, or meaning is not used for it. Nothing to show. */
    IDLE,

    /** Meaning is available and its results are coming (waiting for a pause in typing, or computing). Shows a small progress indicator. */
    WORKING,

    /** Meaning was added to the results. */
    DONE,

    /** Meaning is off or not ready (no model, no key, privacy, backfill not done): keyword only, with a one-line hint. */
    UNAVAILABLE,
}

data class SearchUiState(
    val query: String = "",
    val filters: FilterState = FilterState(),
    val results: List<SearchResult> = emptyList(),
    /** False until the results for the current input have been loaded once, so the screen does not flash "no results". */
    val loaded: Boolean = false,
    val semantic: SemanticPhase = SemanticPhase.IDLE,
) {
    /** A search or a filter is on: the results replace the list of ideas. */
    val active: Boolean get() = query.isNotBlank() || filters.any
}

/**
 * Query and filters of the search with their results. Input lives in the [SavedStateHandle], so it survives
 * rotation and process death; nothing else is stored (no history). The query is debounced, filter changes
 * run at once, and a new input cancels the search still running.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchController(
    private val handle: SavedStateHandle,
    scope: CoroutineScope,
    private val find: suspend (String, SearchFilters) -> List<SearchHit>,
    /** The snippets of the hits, in the same order, read together (not one lookup per hit). */
    private val snippetsOf: suspend (List<SearchHit>, String) -> List<SearchSnippet?>,
    /**
     * Adds results found by meaning to the keyword hits: (query, filters, keyword hits) to the fused list, or null when
     * meaning is not available. Null (the default) means the feature is not wired and search stays keyword only.
     */
    private val semanticOf: (suspend (String, SearchFilters, List<SearchHit>) -> List<SearchHit>?)? = null,
    /** Cheap check that meaning can be used now (settings only, nothing is sent). */
    private val semanticReady: () -> Boolean = { false },
    /** Pause after the last keystroke before the query is embedded: longer for a provider than for the device. */
    private val semanticDelayMs: () -> Long = { SemanticTuning.DEVICE_DELAY_MS },
    /** Emits when the cards changed, so the results follow edits. */
    changes: Flow<Any?> = emptyFlow(),
    private val debounceMs: Long = DEBOUNCE_MS,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val queryFlow: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")
    private val filterFlow = MutableStateFlow(readFilters())

    private class Stage(val results: List<SearchResult>, val loaded: Boolean, val semantic: SemanticPhase = SemanticPhase.IDLE)

    private val results: StateFlow<Stage> = combine(
        queryFlow.debounce { if (it.isBlank()) 0L else debounceMs }.distinctUntilChanged(),
        filterFlow,
        changes.onStart { emit(Unit) },
    ) { query, filters, _ -> query to filters }
        .flatMapLatest { (query, filters) ->
            flow {
                val keyword = findHits(query, filters) ?: return@flow emit(Stage(emptyList(), true))
                val wantsMeaning = semanticOf != null && query.trim().length >= SemanticTuning.MIN_QUERY_CHARS && !SearchQuery.parse(query).isEmpty
                // Keyword results come first, at once. Meaning is added after, and never holds typing back: a new
                // keystroke cancels this flow and starts over.
                val phase = if (wantsMeaning && semanticReady()) SemanticPhase.WORKING else if (wantsMeaning) SemanticPhase.UNAVAILABLE else SemanticPhase.IDLE
                emit(Stage(present(keyword, query), true, phase))
                if (phase != SemanticPhase.WORKING) return@flow
                delay((semanticDelayMs() - debounceMs).coerceAtLeast(0))
                val fused = semanticOf?.let { runCatching { it(query, filters.toFilters(now(), zone()), keyword) }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e else null } }
                if (fused == null) emit(Stage(present(keyword, query), true, SemanticPhase.UNAVAILABLE)) else emit(Stage(present(fused, query), true, SemanticPhase.DONE))
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, Stage(emptyList(), false))

    val state: StateFlow<SearchUiState> = combine(queryFlow, filterFlow, results) { query, filters, found ->
        SearchUiState(query, filters, found.results, found.loaded, found.semantic)
    }.stateIn(scope, SharingStarted.Eagerly, SearchUiState(queryFlow.value, filterFlow.value))

    fun setQuery(text: String) {
        handle[KEY_QUERY] = text
    }

    fun update(change: (FilterState) -> FilterState) {
        val next = change(filterFlow.value)
        filterFlow.value = next
        handle[KEY_STATUSES] = ArrayList(next.statuses.map { it.name })
        handle[KEY_TAGS] = next.tagIds.toLongArray()
        handle[KEY_SOURCES] = ArrayList(next.sources.map { it.name })
        handle[KEY_DATE] = next.date.name
        handle[KEY_FROM] = next.customFrom
        handle[KEY_TO] = next.customTo
        handle[KEY_INCLUDE_HIDDEN] = next.includeHidden
    }

    /** Scroll position of the results, kept with the rest so Back from a card returns to the same place. */
    fun setScroll(index: Int, offset: Int) {
        handle[KEY_SCROLL] = intArrayOf(index, offset)
    }

    val scroll: Pair<Int, Int> get() = handle.get<IntArray>(KEY_SCROLL)?.let { it[0] to it[1] } ?: (0 to 0)

    /**
     * Drops chosen tags that no longer exist or lost their last card. The tag picker lists only tags in
     * use, so such a tag could not be unticked and would leave the list empty.
     */
    fun retainTags(inUse: Set<Long>) {
        if (filterFlow.value.tagIds.all { it in inUse }) return
        update { it.copy(tagIds = it.tagIds.filterTo(HashSet()) { id -> id in inUse }) }
    }

    fun clearAll() {
        setQuery("")
        update { FilterState() }
    }

    private fun readFilters() = FilterState(
        statuses = handle.get<ArrayList<String>>(KEY_STATUSES).orEmpty().mapNotNull { name -> CardStatus.entries.firstOrNull { it.name == name } }.toSet(),
        tagIds = handle.get<LongArray>(KEY_TAGS)?.toSet().orEmpty(),
        sources = handle.get<ArrayList<String>>(KEY_SOURCES).orEmpty().mapNotNull { name -> SearchSource.entries.firstOrNull { it.name == name } }.toSet(),
        date = handle.get<String>(KEY_DATE)?.let { name -> DatePreset.entries.firstOrNull { it.name == name } } ?: DatePreset.ANY,
        customFrom = handle.get<Long>(KEY_FROM),
        customTo = handle.get<Long>(KEY_TO),
        includeHidden = handle.get<Boolean>(KEY_INCLUDE_HIDDEN) ?: false,
    )

    /** The keyword hits, or null when there is nothing to search (no query and no filter, or nothing searchable). */
    private suspend fun findHits(query: String, filters: FilterState): List<SearchHit>? {
        // Text with nothing searchable ("*", "OR") and no filter matches nothing instead of listing every card.
        if (query.isBlank() && !filters.any) return null
        if (query.isNotBlank() && SearchQuery.parse(query).isEmpty && !filters.any) return null
        return find(query, filters.toFilters(now(), zone()))
    }

    private suspend fun present(hits: List<SearchHit>, query: String): List<SearchResult> = withContext(work) {
        val shown = hits.take(SNIPPET_LIMIT)
        val snippets = snippetsOf(shown, query)
        hits.mapIndexed { i, hit -> SearchResult(hit, if (i < shown.size) snippets.getOrNull(i) else null) }
    }

    companion object {
        const val DEBOUNCE_MS = 150L
        const val SNIPPET_LIMIT = 200
        private const val KEY_QUERY = "search.query"
        private const val KEY_STATUSES = "search.statuses"
        private const val KEY_TAGS = "search.tags"
        private const val KEY_SOURCES = "search.sources"
        private const val KEY_DATE = "search.date"
        private const val KEY_FROM = "search.from"
        private const val KEY_TO = "search.to"
        private const val KEY_INCLUDE_HIDDEN = "search.includeHidden"
        private const val KEY_SCROLL = "search.scroll"
    }
}
