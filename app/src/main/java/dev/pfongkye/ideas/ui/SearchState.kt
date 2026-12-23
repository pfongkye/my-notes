package dev.pfongkye.ideas.ui

import androidx.lifecycle.SavedStateHandle
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.SearchFilters
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchQuery
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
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
) {
    /** A custom date without any date filters nothing, so it counts as no date. */
    private val dateOn: Boolean get() = date != DatePreset.ANY && (date != DatePreset.CUSTOM || customFrom != null || customTo != null)

    val any: Boolean get() = statuses.isNotEmpty() || tagIds.isNotEmpty() || sources.isNotEmpty() || dateOn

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
        return SearchFilters(statuses, tagIds, sources, from, to)
    }
}

/** A found card with the text to show under its title. [snippet] is null without a query or past the first [SearchController.SNIPPET_LIMIT] hits. */
data class SearchResult(val hit: SearchHit, val snippet: SearchSnippet?)

data class SearchUiState(
    val query: String = "",
    val filters: FilterState = FilterState(),
    val results: List<SearchResult> = emptyList(),
    /** False until the results for the current input have been loaded once, so the screen does not flash "no results". */
    val loaded: Boolean = false,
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
    /** Emits when the cards changed, so the results follow edits. */
    changes: Flow<Any?> = emptyFlow(),
    private val debounceMs: Long = DEBOUNCE_MS,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val work: CoroutineDispatcher = Dispatchers.Default,
) {
    private val queryFlow: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")
    private val filterFlow = MutableStateFlow(readFilters())

    private val results: StateFlow<Pair<List<SearchResult>, Boolean>> = combine(
        queryFlow.debounce { if (it.isBlank()) 0L else debounceMs }.distinctUntilChanged(),
        filterFlow,
        changes.onStart { emit(Unit) },
    ) { query, filters, _ -> query to filters }
        .flatMapLatest { (query, filters) -> flow { emit(run(query, filters) to true) } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList<SearchResult>() to false)

    val state: StateFlow<SearchUiState> = combine(queryFlow, filterFlow, results) { query, filters, found ->
        SearchUiState(query, filters, found.first, found.second)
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
    )

    private suspend fun run(query: String, filters: FilterState): List<SearchResult> {
        // Text with nothing searchable ("*", "OR") and no filter matches nothing instead of listing every card.
        if (query.isBlank() && !filters.any) return emptyList()
        if (query.isNotBlank() && SearchQuery.parse(query).isEmpty && !filters.any) return emptyList()
        val hits = find(query, filters.toFilters(now(), zone()))
        return withContext(work) {
            val shown = hits.take(SNIPPET_LIMIT)
            val snippets = snippetsOf(shown, query)
            hits.mapIndexed { i, hit -> SearchResult(hit, if (i < shown.size) snippets.getOrNull(i) else null) }
        }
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
        private const val KEY_SCROLL = "search.scroll"
    }
}
