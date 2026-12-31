package dev.pfongkye.ideas.expenses.links

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * What the "Receipts to link" entry shows: the suggestions in [state], refreshed after a receipt was read, after a bank
 * sync, when the list opens and after each action. The count for the badge is [count]. No notification is sent. The list
 * lives in the database (receipts, movements) and the rejections are stored, so a new controller after a restart shows
 * the same list without the pairs the user refused.
 */
class ReceiptLinkController(private val proposals: ReceiptLinkProposals, private val linker: ReceiptLinker) {
    private val mutable = MutableStateFlow<List<ReceiptLinkSuggestion>>(emptyList())
    val state: StateFlow<List<ReceiptLinkSuggestion>> = mutable.asStateFlow()
    private val lock = Mutex()

    val count: Int get() = mutable.value.size

    suspend fun refresh() {
        lock.withLock { mutable.value = proposals.compute() }
    }

    suspend fun link(suggestion: ReceiptLinkSuggestion, bankTxId: Long): LinkOutcome =
        linker.link(suggestion.receipt.ref, bankTxId).also { refresh() }

    /** "Not this one": the pair is not proposed again. */
    suspend fun reject(suggestion: ReceiptLinkSuggestion, bankTxId: Long) {
        linker.reject(suggestion.receipt.key, bankTxId)
        refresh()
    }

    suspend fun unlink(expenseId: Long): UnlinkOutcome = linker.unlink(expenseId).also { refresh() }
}
