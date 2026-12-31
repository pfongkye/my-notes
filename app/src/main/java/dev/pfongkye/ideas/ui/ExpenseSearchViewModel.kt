package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.SemanticTuning
import dev.pfongkye.ideas.expenses.search.ExpenseSearchFilter
import dev.pfongkye.ideas.expenses.search.ExpenseSearchHit
import dev.pfongkye.ideas.expenses.search.ExpenseSearchResult
import dev.pfongkye.ideas.expenses.search.SearchMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The date choices of the expense search. They are resolved when the search runs, so "last 30 days" stays current. */
enum class ExpenseDatePreset { ANY, DAYS_30, THIS_YEAR }

/** The filters as the user set them: a date choice and the categories to keep (empty means all). */
data class ExpenseSearchFilterState(
    val date: ExpenseDatePreset = ExpenseDatePreset.ANY,
    val categoryIds: Set<Long> = emptySet(),
) {
    fun toFilter(today: LocalDate): ExpenseSearchFilter = ExpenseSearchFilter(
        fromDay = when (date) {
            ExpenseDatePreset.ANY -> null
            ExpenseDatePreset.DAYS_30 -> today.minusDays(29).toEpochDay()
            ExpenseDatePreset.THIS_YEAR -> today.withDayOfYear(1).toEpochDay()
        },
        categoryIds = categoryIds,
    )
}

/** The hits of one kind, in rank order. */
data class ExpenseSearchGroup(val kind: EmbeddingKind, val hits: List<ExpenseSearchHit>)

/** The cloud provider and model that would embed expense text, for the consent card and the status line. */
data class CloudTarget(val provider: String, val model: String)

/**
 * What the expense search screen shows. [mode] is null while there is no query. [working] is true between the keyword
 * results and the results by meaning. [consentDismissed] hides the consent card after "Keep keyword search only".
 */
data class ExpenseSearchUiState(
    val query: String = "",
    val filter: ExpenseSearchFilterState = ExpenseSearchFilterState(),
    val groups: List<ExpenseSearchGroup> = emptyList(),
    val mode: SearchMode? = null,
    val indexed: Int = 0,
    val total: Int = 0,
    val working: Boolean = false,
    /** False until the results for the current input have been loaded once, so the screen does not flash "no results". */
    val loaded: Boolean = false,
    /** Set when a cloud provider embeds, null when the phone does. */
    val cloud: CloudTarget? = null,
    val consentDismissed: Boolean = false,
) {
    val hasQuery: Boolean get() = query.isNotBlank()
}

/**
 * Query and filter of the expense search with their results. Like the card search, the input lives in the
 * [SavedStateHandle], the query is debounced, the keyword results appear first and the results by meaning replace them
 * once the model answered, and a new input cancels the search still running. The search re-runs when [changes] emits
 * (an expense was saved or removed) and after the consent and reindex actions.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class ExpenseSearchController(
    private val handle: SavedStateHandle,
    private val scope: CoroutineScope,
    /** (query, filter, meaning): the keyword hits alone when [meaning] is false, the fused hits when true. Never throws except on cancellation. */
    private val find: suspend (String, ExpenseSearchFilter, Boolean) -> ExpenseSearchResult,
    private val cloud: () -> CloudTarget? = { null },
    private val onAllowCloud: suspend () -> Unit = {},
    private val onReindex: suspend () -> Unit = {},
    private val onRevokeCloud: suspend () -> Unit = {},
    changes: Flow<Any?> = emptyFlow(),
    /** Pause after the last keystroke before the query is embedded: longer for a provider than for the phone. */
    private val semanticDelayMs: () -> Long = { SemanticTuning.DEVICE_DELAY_MS },
    private val debounceMs: Long = DEBOUNCE_MS,
    private val today: () -> LocalDate = { LocalDate.now() },
) {
    private val queryFlow: StateFlow<String> = handle.getStateFlow(KEY_QUERY, "")
    private val filterFlow = MutableStateFlow(readFilter())
    private val dismissedFlow: StateFlow<Boolean> = handle.getStateFlow(KEY_DISMISSED, false)

    /** Bumped by the consent and reindex actions so the search runs again. */
    private val refresh = MutableStateFlow(0)

    private class Stage(
        val groups: List<ExpenseSearchGroup>,
        val loaded: Boolean,
        val mode: SearchMode? = null,
        val indexed: Int = 0,
        val total: Int = 0,
        val working: Boolean = false,
    )

    private val results: StateFlow<Stage> = combine(
        queryFlow.debounce { if (it.isBlank()) 0L else debounceMs }.distinctUntilChanged(),
        filterFlow,
        refresh,
        changes.onStart { emit(Unit) },
    ) { query, filter, _, _ -> query to filter }
        .flatMapLatest { (query, filterState) ->
            flow {
                if (query.isBlank()) return@flow emit(Stage(emptyList(), true))
                val filter = filterState.toFilter(today())
                // Keyword results come first, at once. Meaning is added after, and never holds typing back: a new
                // keystroke cancels this flow and starts over.
                val keyword = find(query, filter, false)
                val wantsMeaning = keyword.mode == SearchMode.HYBRID
                emit(keyword.toStage(working = wantsMeaning))
                if (!wantsMeaning) return@flow
                delay((semanticDelayMs() - debounceMs).coerceAtLeast(0))
                val fused = try {
                    find(query, filter, true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                emit((fused ?: ExpenseSearchResult(keyword.hits, SearchMode.KEYWORD_ONLY_ERROR)).toStage(working = false))
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, Stage(emptyList(), false))

    val state: StateFlow<ExpenseSearchUiState> = combine(queryFlow, filterFlow, dismissedFlow, results) { query, filter, dismissed, found ->
        ExpenseSearchUiState(
            query, filter, found.groups, found.mode, found.indexed, found.total, found.working, found.loaded,
            cloud = cloud(), consentDismissed = dismissed,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ExpenseSearchUiState(queryFlow.value, filterFlow.value))

    fun setQuery(text: String) {
        handle[KEY_QUERY] = text
    }

    fun setDate(date: ExpenseDatePreset) = updateFilter { it.copy(date = date) }

    /** Adds the category to the filter, or removes it when it is already in. */
    fun toggleCategory(categoryId: Long) = updateFilter {
        it.copy(categoryIds = if (categoryId in it.categoryIds) it.categoryIds - categoryId else it.categoryIds + categoryId)
    }

    /** "All categories": no category filter. */
    fun clearCategories() = updateFilter { it.copy(categoryIds = emptySet()) }

    /** The user allowed expense text for the cloud provider: record it, queue the index and search again. */
    fun allowCloud() {
        scope.launch {
            onAllowCloud()
            handle[KEY_DISMISSED] = false
            refresh.value++
        }
    }

    /** "Keep keyword search only": hides the consent card until the next time the screen opens. */
    fun keepKeywordOnly() {
        handle[KEY_DISMISSED] = true
    }

    /** The user takes the cloud consent back: nothing more is sent, the card is not offered again until the screen reopens. */
    fun revokeCloud() {
        scope.launch {
            onRevokeCloud()
            handle[KEY_DISMISSED] = true
            refresh.value++
        }
    }

    /** Clears the expense vectors and queues a new run. */
    fun reindex() {
        scope.launch {
            onReindex()
            refresh.value++
        }
    }

    private fun updateFilter(change: (ExpenseSearchFilterState) -> ExpenseSearchFilterState) {
        val next = change(filterFlow.value)
        filterFlow.value = next
        handle[KEY_DATE] = next.date.name
        handle[KEY_CATEGORY] = next.categoryIds.sorted().toLongArray()
    }

    private fun readFilter() = ExpenseSearchFilterState(
        date = handle.get<String>(KEY_DATE)?.let { name -> ExpenseDatePreset.entries.firstOrNull { it.name == name } } ?: ExpenseDatePreset.ANY,
        categoryIds = handle.get<LongArray>(KEY_CATEGORY)?.toSet().orEmpty(),
    )

    private fun ExpenseSearchResult.toStage(working: Boolean): Stage {
        val groups = listOf(EmbeddingKind.EXPENSE, EmbeddingKind.PRODUCT, EmbeddingKind.BANK)
            .map { kind -> ExpenseSearchGroup(kind, hits.filter { it.kind == kind }) }
            .filter { it.hits.isNotEmpty() }
        return Stage(groups, true, mode, indexed, total, working)
    }

    companion object {
        const val DEBOUNCE_MS = 150L
        private const val KEY_QUERY = "expenseSearch.query"
        private const val KEY_DATE = "expenseSearch.date"
        private const val KEY_CATEGORY = "expenseSearch.categories"
        private const val KEY_DISMISSED = "expenseSearch.consentDismissed"
    }
}

/** Wires [ExpenseSearchController] to the app container. */
class ExpenseSearchViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container

    private val controller = ExpenseSearchController(
        handle = handle,
        scope = viewModelScope,
        find = { query, filter, meaning -> container.expenseSearch.search(query, filter, meaning) },
        cloud = {
            if (container.embeddingIsCloud()) {
                val settings = container.settings
                val provider = settings.provider(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS)
                CloudTarget(providerLabel(provider), settings.model(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS, provider))
            } else {
                null
            }
        },
        onAllowCloud = container::allowExpenseSearch,
        onReindex = container::reindexExpenses,
        onRevokeCloud = container::revokeExpenseSearch,
        changes = container.expenseChanges(),
        semanticDelayMs = { if (container.embeddingIsCloud()) SemanticTuning.CLOUD_DELAY_MS else SemanticTuning.DEVICE_DELAY_MS },
    )

    val state: StateFlow<ExpenseSearchUiState> = controller.state

    fun setQuery(text: String) = controller.setQuery(text)
    fun setDate(date: ExpenseDatePreset) = controller.setDate(date)
    fun toggleCategory(categoryId: Long) = controller.toggleCategory(categoryId)
    fun clearCategories() = controller.clearCategories()
    fun allowCloud() = controller.allowCloud()
    fun keepKeywordOnly() = controller.keepKeywordOnly()
    fun reindex() = controller.reindex()
    fun revokeCloud() = controller.revokeCloud()

    private fun providerLabel(provider: dev.pfongkye.ideas.ai.Provider) = when (provider) {
        dev.pfongkye.ideas.ai.Provider.GEMINI -> "Gemini"
        dev.pfongkye.ideas.ai.Provider.OPENAI -> "OpenAI"
        dev.pfongkye.ideas.ai.Provider.OPENROUTER -> "OpenRouter"
    }
}
