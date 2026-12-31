package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.sync.HouseholdUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Thin wrapper of [dev.pfongkye.ideas.sync.HouseholdController], which holds the logic and is unit tested. */
class HouseholdViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val controller = container.household
    private var syncJob: Job? = null

    val state: StateFlow<HouseholdUiState> = controller.state

    /** Held expenses waiting for review. */
    val duplicates: StateFlow<Int> = container.duplicateReview.count().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch { controller.refresh() }
    }

    fun create() {
        viewModelScope.launch { controller.createHousehold() }
    }

    fun join(text: String) {
        viewModelScope.launch { controller.join(text) }
    }

    fun scanFailed() = controller.scanFailed()

    fun showQr() = controller.showQr()

    fun hideQr() {
        viewModelScope.launch { controller.hideQr() }
    }

    fun rotateKey() {
        viewModelScope.launch { controller.rotateKey() }
    }

    fun leave() {
        viewModelScope.launch { controller.leave() }
    }

    fun dismiss() {
        viewModelScope.launch { controller.dismiss() }
    }

    /** One window at a time: the controller ignores a second call, and so does this. */
    fun syncNow() {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch { controller.syncNow() }
    }

    /** Closes the radio and returns to the paired screen. Also called when the screen is left. */
    fun cancelSync() {
        syncJob?.cancel()
    }
}
