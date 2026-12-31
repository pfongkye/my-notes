package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.sync.DuplicatePair
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Thin wrapper of [dev.pfongkye.ideas.sync.DuplicateReview]. Budget alerts raised by a decision are posted like those of a sync. */
class DuplicatesViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val review = container.duplicateReview

    val pairs: StateFlow<List<DuplicatePair>> = review.pending().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val currency: String get() = container.expenses.currency()

    fun keepBoth(syncId: String) {
        viewModelScope.launch { container.household.postAlerts(review.keepBoth(syncId)) }
    }

    fun merge(syncId: String) {
        viewModelScope.launch { container.household.postAlerts(review.merge(syncId)) }
    }
}
