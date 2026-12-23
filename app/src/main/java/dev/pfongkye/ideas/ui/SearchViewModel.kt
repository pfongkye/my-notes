package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.TagCount
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/** Search of the Notes home. Query and filters are kept in the saved state. */
class SearchViewModel(application: Application, handle: SavedStateHandle) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container

    val controller = SearchController(handle, viewModelScope, container.search::search, container.search::snippet, changes = container.cards.observeCards())

    val state: StateFlow<SearchUiState> = controller.state

    /** Tags in use with their number of cards, for the tag picker. */
    val tagCounts: StateFlow<List<TagCount>> = container.search.observeTagCounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}
