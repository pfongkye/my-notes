package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.expenses.bank.Aspsp
import dev.pfongkye.ideas.expenses.bank.BankSyncUiState
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Thin wrapper of [dev.pfongkye.ideas.expenses.bank.BankSyncController], which holds the logic and is unit tested. */
class BankSyncViewModel(application: Application) : AndroidViewModel(application) {
    private val controller = (application as IdeasApp).container.bankSync

    val state: StateFlow<BankSyncUiState> = controller.state

    init {
        controller.refresh()
    }

    fun refresh() = controller.refresh()

    fun saveApplicationId(id: String) = controller.setApplicationId(id)

    fun generateKey() = controller.generateKey()

    fun loadBanks() {
        viewModelScope.launch { controller.loadBanks() }
    }

    fun connect(bank: Aspsp) {
        viewModelScope.launch { controller.connect(bank) }
    }

    fun reconnect() {
        viewModelScope.launch { controller.reconnect() }
    }

    fun loginPageClosed() = controller.loginPageClosed()

    fun cancelLogin() = controller.cancelLogin()

    fun finishLogin(input: String) {
        viewModelScope.launch { controller.finishLogin(input) }
    }

    fun syncNow() {
        viewModelScope.launch { controller.syncNow() }
    }

    fun disconnect() {
        viewModelScope.launch { controller.disconnect() }
    }

    fun setPeriodic(on: Boolean) = controller.setPeriodic(on)

    fun setPerDay(perDay: Int) = controller.setPerDay(perDay)

    fun dismissMessage() = controller.dismissMessage()
}
