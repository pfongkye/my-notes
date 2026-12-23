package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.SemanticTuning
import dev.pfongkye.ideas.data.TagCount
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Search of the Notes home. Query and filters are kept in the saved state. */
class SearchViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container

    val controller = SearchController(handle, viewModelScope, container.search::search, container.search::snippets, changes = container.search.observeChanges(),
        semanticOf = container.semanticSearch::fuse,
        semanticReady = container.semanticSearch::isReady,
        semanticDelayMs = { if (container.embeddingIsCloud()) SemanticTuning.CLOUD_DELAY_MS else SemanticTuning.DEVICE_DELAY_MS },
    )

    val state: StateFlow<SearchUiState> = controller.state

    init {
        viewModelScope.launch { container.search.observeTagCounts().collect { counts -> controller.retainTags(counts.map { it.id }.toSet()) } }
    }

    /** Tags in use with their number of cards, for the tag picker. */
    val tagCounts: StateFlow<List<TagCount>> = container.search.observeTagCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
