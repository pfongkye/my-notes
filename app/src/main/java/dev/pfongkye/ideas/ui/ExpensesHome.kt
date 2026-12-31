package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.BudgetLevel
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.ExpenseGrouping
import dev.pfongkye.ideas.expenses.ExpenseGroup
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.groupExpenses
import dev.pfongkye.ideas.expenses.PendingReceipt
import dev.pfongkye.ideas.expenses.categoryLabel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The locale of the app, read so that the screen recomposes when it changes. */
@Composable
internal fun appLocale(): Locale = androidx.compose.ui.platform.LocalLocale.current.platformLocale

internal val WarningColor = Color(0xFFF9A825)

@Composable
internal fun levelColor(level: BudgetLevel): Color = when (level) {
    BudgetLevel.OK -> MaterialTheme.colorScheme.primary
    BudgetLevel.WARNING -> WarningColor
    BudgetLevel.OVER -> MaterialTheme.colorScheme.error
}

@Composable
internal fun categoryName(category: ExpenseCategoryEntity?): String {
    if (category == null) return stringResource(R.string.expense_cat_uncategorized)
    val resources = androidx.compose.ui.platform.LocalResources.current
    return categoryLabel(resources, category)
}

/** The month overview: month header, summary, budget alerts and the month list in collapsible sections, by day or by category. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpensesHome(
    state: ExpensesState,
    onPreviousMonth: () -> Unit = {},
    onNextMonth: () -> Unit = {},
    onSave: (ExpenseEntity, List<dev.pfongkye.ideas.expenses.ReceiptLine>) -> Unit = { _, _ -> },
    onDelete: (ExpenseEntity) -> Unit = {},
    onUndoDelete: (ExpenseEntity) -> Unit = {},
    onFinalizeDelete: (ExpenseEntity) -> Unit = {},
    /** Gives the add sheet receipts, voice and barcode. Null in previews and screenshots: the sheet then offers text entry only. */
    viewModel: ExpensesViewModel? = null,
    /** Adds an item bought before again, from the chips of the add sheet. */
    onGroupingChange: (ExpenseGrouping) -> Unit = {},
    onDismissAlert: (BudgetAlertEvent) -> Unit = {},
    onOpenBudgets: () -> Unit = {},
    onOpenCategories: () -> Unit = {},
    onOpenInventory: () -> Unit = {},
    onOpenBank: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    onOpenHousehold: () -> Unit = {},
    /** Held household expenses waiting for review: a banner shows while it is above 0. */
    duplicateCount: Int = 0,
    onOpenDuplicates: () -> Unit = {},
    /** The "Receipts to link" screen. Its entry shows only while [ExpensesState.receiptLinks] is not empty. */
    onOpenReceiptLinks: () -> Unit = {},
    /** Links a proposed receipt to a movement from a hint (pending receipt sheet, bank draft). True when it was linked. */
    onLinkReceipt: suspend (dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion, Long) -> Boolean = { _, _ -> false },
    /** The id of an expense a search result asked to open: its edit sheet opens once the expense is in the shown month. */
    openExpenseRequest: Long? = null,
    onExpenseRequestHandled: () -> Unit = {},
    /** The id of a pending receipt a notification asked to open. */
    openPendingRequest: String? = null,
    onCompletePending: (String, ExpenseEntity, List<dev.pfongkye.ideas.expenses.ReceiptLine>) -> Unit = { _, _, _ -> },
) {
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<Long?>(null) }
    // The receipt read in the background that the open sheet was started from.
    var openPendingId by rememberSaveable { mutableStateOf<String?>(null) }
    var discardPendingId by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(openPendingRequest, state.pending) {
        val id = openPendingRequest ?: return@LaunchedEffect
        if (state.pending.none { it.id == id }) return@LaunchedEffect
        editingId = null
        openPendingId = id
        sheetOpen = true
        viewModel?.pendingOpened(id)
    }
    // The bank draft the open sheet edits: the sheet then saves it as the expense of that draft.
    var bankEditId by rememberSaveable { mutableStateOf<Long?>(null) }
    var bankSuggestion by rememberSaveable { mutableStateOf<Long?>(null) }
    val bankEditing = bankEditId?.let { id -> state.bankDrafts.firstOrNull { it.draft.id == id }?.let { viewModel?.bankPrefill(it.draft, bankSuggestion) } }
    val editing = state.expenses.firstOrNull { it.id == editingId } ?: bankEditing
    var confirmAllAsk by rememberSaveable { mutableStateOf(false) }
    val confirmAllFailed = stringResource(R.string.bank_confirm_all_failed)
    LaunchedEffect(openExpenseRequest, state.expenses) {
        val id = openExpenseRequest ?: return@LaunchedEffect
        if (state.expenses.none { it.id == id }) return@LaunchedEffect
        openPendingId = null
        bankEditId = null
        editingId = id
        sheetOpen = true
        onExpenseRequestHandled()
    }
    val bankDismissedMessage = stringResource(R.string.bank_draft_dismissed)
    val syncMessage = state.bankEntry.message
    val syncMessageText = syncMessage?.let { bankMessageText(it) }
    LaunchedEffect(syncMessage) {
        if (syncMessageText != null) {
            // Clearing the message restarts this effect, so the snackbar runs in the screen scope to stay up.
            viewModel?.bankMessageShown()
            scope.launch { snackbar.showSnackbar(syncMessageText) }
        }
    }
    val deletedMessage = stringResource(R.string.expense_deleted)
    val undoLabel = stringResource(R.string.action_undo)
    val resources = androidx.compose.ui.platform.LocalResources.current
    val locale = appLocale()
    val categories = state.categories.associateBy { it.id }
    // Optimistic: the screen shows the choice at once, and works without a ViewModel (tests, previews).
    var grouping by remember(state.grouping) { mutableStateOf(state.grouping) }
    val collapsedSections = rememberCollapsedSections()
    val categoryLabels = androidx.compose.ui.platform.LocalResources.current
    val groups = remember(state.expenses, state.categories, grouping, categoryLabels) {
        groupExpenses(state.expenses, grouping, state.categories) { categoryLabel(categoryLabels, it) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.module_expenses_title)) },
                actions = {
                    // Narrower than the default 48 dp so the three text buttons still fit on one line at 360 dp and font 1.3.
                    IconButton(onClick = onOpenSearch, modifier = Modifier.size(32.dp)) {
                        Icon(SearchIcons.Search, contentDescription = stringResource(R.string.expense_search_open))
                    }
                    TextButton(onClick = onOpenInventory) { Text(stringResource(R.string.inventory_title)) }
                    TextButton(onClick = onOpenCategories) { Text(stringResource(R.string.expense_categories)) }
                    TextButton(onClick = onOpenBudgets) { Text(stringResource(R.string.expense_budgets)) }
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                            Icon(SearchIcons.More, contentDescription = stringResource(R.string.household_menu))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.household_title)) },
                                onClick = { menuOpen = false; onOpenHousehold() },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { editingId = null; sheetOpen = true }) { Text(stringResource(R.string.expense_add)) }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { MonthHeader(state, onPreviousMonth, onNextMonth) }
            item { SummaryCard(state) }
            item(key = "bank-link") {
                BankEntryCard(
                    status = BankStatus.of(state.bankEntry, state.bankDrafts.size),
                    syncing = state.bankEntry.syncing,
                    onOpen = onOpenBank,
                    onSyncNow = { viewModel?.syncBank() },
                )
            }
            if (state.receiptLinks.isNotEmpty()) {
                item(key = "receipt-links") { ReceiptLinksEntry(state.receiptLinks.size, onOpenReceiptLinks) }
            }
            if (duplicateCount > 0) {
                item(key = "household-duplicates") {
                    Card(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenDuplicates),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.household_duplicates_banner, duplicateCount, duplicateCount),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = onOpenDuplicates) { Text(stringResource(R.string.household_duplicates_review)) }
                        }
                    }
                }
            }
            if (state.bankDrafts.isNotEmpty()) {
                item(key = "bank-title") {
                    Text(stringResource(R.string.bank_drafts_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.bank_drafts_hint), style = MaterialTheme.typography.bodySmall)
                    val confirmable = state.bankDrafts.count { it.match == null }
                    if (confirmable > 0) {
                        TextButton(onClick = { confirmAllAsk = true }) { Text(stringResource(R.string.bank_confirm_all, confirmable)) }
                    }
                }
                items(state.bankDrafts, key = { "bank-${it.draft.id}" }) { view ->
                    BankDraftCard(
                        view = view,
                        hint = { DraftLinkHint(state, view.draft.id) { s, tx -> scope.launch { onLinkReceipt(s, tx) } } },
                        onConfirm = { viewModel?.confirmBankDraft(view.draft.id, viewModel.bankPrefill(view.draft)) },
                        onEdit = {
                            scope.launch {
                                bankSuggestion = viewModel?.suggestedCategory(view.draft)
                                editingId = null; openPendingId = null; bankEditId = view.draft.id; sheetOpen = true
                            }
                        },
                        onLink = { view.match?.let { viewModel?.linkBankDraft(view.draft.id, it.id) } },
                        onDismiss = {
                            viewModel?.dismissBankDraft(view.draft.id)
                            scope.launch {
                                snackbar.currentSnackbarData?.dismiss()
                                val result = snackbar.showSnackbar(bankDismissedMessage, undoLabel, duration = SnackbarDuration.Long)
                                if (result == SnackbarResult.ActionPerformed) viewModel?.reopenBankDraft(view.draft.id)
                            }
                        },
                    )
                }
            }
            item { ExpensesOverview(state) }
            items(state.alerts, key = { "alert-${it.budget.id}-${it.level}" }) { event ->
                AlertBanner(event, state, categories, onDismiss = { onDismissAlert(event) })
            }
            if (state.pending.isNotEmpty()) {
                item(key = "pending-title") {
                    Text(stringResource(R.string.expense_pending_title), style = MaterialTheme.typography.titleSmall)
                }
                items(state.pending, key = { "pending-${it.id}" }) { pending ->
                    PendingReceiptCard(
                        pending = pending,
                        currency = state.currency,
                        file = viewModel?.receiptFile(pending.receiptPath),
                        onOpen = { editingId = null; openPendingId = pending.id; sheetOpen = true; viewModel?.pendingOpened(pending.id) },
                        onRetry = { viewModel?.retryReading(pending.id) },
                        onDiscard = { discardPendingId = pending.id },
                    )
                }
            }
            if (state.expenses.isEmpty()) {
                item { Text(stringResource(R.string.expense_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp)) }
            } else {
                item(key = "grouping") { GroupingControl(grouping) { grouping = it; onGroupingChange(it) } }
            }
            groups.forEach { group ->
                val collapsed = collapsedSections.isCollapsed(group.key)
                item(key = group.key) {
                    GroupHeader(
                        group = group,
                        category = group.categoryId?.let { categories[it] },
                        currency = state.currency,
                        collapsed = collapsed,
                        onToggle = { collapsedSections.toggle(group.key) },
                        modifier = Modifier.animateItem(),
                    )
                }
                if (!collapsed) {
                    items(group.expenses, key = { "${group.key}-${it.id}" }) { expense ->
                        ExpenseRow(
                            expense = expense,
                            category = categories[expense.categoryId],
                            currency = state.currency,
                            showDate = grouping == ExpenseGrouping.CATEGORY,
                            onClick = { editingId = expense.id; sheetOpen = true },
                            onDelete = {
                                onDelete(expense)
                                scope.launch {
                                    snackbar.currentSnackbarData?.dismiss()
                                    val result = snackbar.showSnackbar(deletedMessage, undoLabel, duration = SnackbarDuration.Long)
                                    if (result == SnackbarResult.ActionPerformed) onUndoDelete(expense) else onFinalizeDelete(expense)
                                }
                            },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
            }
            item { Box(Modifier.size(72.dp)) }
        }
    }
    if (sheetOpen) {
        AddExpenseSheet(
            state = state,
            editing = editing,
            viewModel = viewModel,
            fromPendingId = openPendingId,
            onSave = { expense, lines ->
                val draftId = bankEditId
                if (draftId != null) viewModel?.confirmBankDraft(draftId, expense) else onSave(expense, lines)
                sheetOpen = false; editingId = null; bankEditId = null
            },
            onSavePending = { id, expense, lines -> onCompletePending(id, expense, lines); sheetOpen = false; openPendingId = null },
            onLinkReceipt = { s, tx -> scope.launch { if (onLinkReceipt(s, tx)) { sheetOpen = false; openPendingId = null } } },
            onDismiss = { sheetOpen = false; editingId = null; openPendingId = null; bankEditId = null },
        )
    }
    if (confirmAllAsk) {
        val confirmable = state.bankDrafts.count { it.match == null }
        val withMatch = state.bankDrafts.size - confirmable
        AlertDialog(
            onDismissRequest = { confirmAllAsk = false },
            title = { Text(stringResource(R.string.bank_confirm_all_title)) },
            text = {
                Text(
                    pluralStringResource(R.plurals.bank_confirm_all_message, confirmable, confirmable) +
                        if (withMatch > 0) "\n" + pluralStringResource(R.plurals.bank_confirm_all_left, withMatch, withMatch) else "",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmAllAsk = false
                    scope.launch {
                        val outcome = viewModel?.confirmAllBankDrafts() ?: return@launch
                        snackbar.currentSnackbarData?.dismiss()
                        if (outcome.failed) {
                            snackbar.showSnackbar(confirmAllFailed)
                            return@launch
                        }
                        val result = snackbar.showSnackbar(
                            resources.getQuantityString(R.plurals.bank_confirm_all_done, outcome.confirmed.size, outcome.confirmed.size, outcome.leftForReview), undoLabel, duration = SnackbarDuration.Long,
                        )
                        if (result == SnackbarResult.ActionPerformed) viewModel.undoConfirmAll(outcome.confirmed)
                    }
                }) { Text(stringResource(R.string.bank_confirm_all_action)) }
            },
            dismissButton = { TextButton(onClick = { confirmAllAsk = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    state.bankLinkOffer?.let { offer ->
        val locale = appLocale()
        AlertDialog(
            onDismissRequest = { viewModel?.dismissLinkOffer() },
            title = { Text(stringResource(R.string.bank_link_offer_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.bank_link_offer_message, offer.expenseTitle))
                    offer.drafts.forEach { draft ->
                        TextButton(onClick = { viewModel?.linkBankDraft(draft.id, offer.expenseId) }) {
                            Text("${draft.label} · ${Money.format(draft.amountMinor, draft.currency, locale)} · ${LocalDate.ofEpochDay(draft.dateDay).format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))}")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewModel?.dismissLinkOffer() }) { Text(stringResource(R.string.bank_link_offer_later)) } },
        )
    }
    state.categoryPropagation?.let { propagation ->
        CategoryPropagationHost(
            propagation = propagation,
            state = state,
            onApply = { ids, categoryId -> viewModel?.applyCategoryPropagation(ids, categoryId) },
            onKeep = { viewModel?.keepCategoriesAsIs() },
            onDismiss = { viewModel?.dismissCategoryPropagation() },
        )
    }
    discardPendingId?.let { id ->
        AlertDialog(
            onDismissRequest = { discardPendingId = null },
            title = { Text(stringResource(R.string.expense_pending_discard_title)) },
            text = { Text(stringResource(R.string.expense_pending_discard_message)) },
            confirmButton = {
                TextButton(onClick = { viewModel?.discardPending(id); discardPendingId = null }) { Text(stringResource(R.string.expense_pending_discard)) }
            },
            dismissButton = { TextButton(onClick = { discardPendingId = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** A bank movement waiting for the user: what the bank says and the four things they can do with it. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BankDraftCard(view: BankDraftView, hint: @Composable () -> Unit, onConfirm: () -> Unit, onEdit: () -> Unit, onLink: () -> Unit, onDismiss: () -> Unit) {
    val draft = view.draft
    val locale = appLocale()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(draft.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(Money.format(draft.amountMinor, draft.currency, locale), style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                LocalDate.ofEpochDay(draft.dateDay).format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale)) +
                    if (draft.booked) "" else " · " + stringResource(R.string.bank_draft_not_booked),
                style = MaterialTheme.typography.bodySmall,
            )
            view.match?.let { match ->
                Text(
                    stringResource(R.string.bank_draft_match, match.title, LocalDate.ofEpochDay(match.dateDay).format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(locale))),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            hint()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (view.match != null) OutlinedButton(onClick = onLink) { Text(stringResource(R.string.bank_draft_link)) }
                Button(onClick = onConfirm) { Text(stringResource(R.string.bank_draft_confirm)) }
                TextButton(onClick = onEdit) { Text(stringResource(R.string.action_edit)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.bank_draft_dismiss)) }
            }
        }
    }
}

@Composable
private fun MonthHeader(state: ExpensesState, onPrevious: () -> Unit, onNext: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        TextButton(onClick = onPrevious) { Text("‹ " + stringResource(R.string.expense_previous)) }
        Text(
            state.month.yearMonth.format(DateTimeFormatter.ofPattern("LLLL yyyy", appLocale())).replaceFirstChar { it.uppercase() },
            style = MaterialTheme.typography.titleMedium,
        )
        TextButton(onClick = onNext) { Text(stringResource(R.string.expense_next) + " ›") }
    }
}

@Composable
private fun SummaryCard(state: ExpensesState) {
    val locale = appLocale()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.expense_spent), style = MaterialTheme.typography.labelMedium)
            Text(Money.format(state.total, state.currency, locale), style = MaterialTheme.typography.headlineMedium)
            val overall = state.overall
            if (overall == null) {
                Text(stringResource(R.string.expense_no_budget), style = MaterialTheme.typography.bodySmall)
            } else {
                BudgetBar(overall, state.currency)
            }
        }
    }
}

/** The progress of a budget: coloured by level, with what is left or how much it is over. */
@Composable
internal fun BudgetBar(status: BudgetStatus, currency: String) {
    val locale = appLocale()
    val color = levelColor(status.level)
    Text(
        stringResource(R.string.expense_budget_of, Money.format(status.limit, currency, locale), status.percent),
        style = MaterialTheme.typography.bodySmall,
    )
    LinearProgressIndicator(progress = { (status.percent / 100f).coerceIn(0f, 1f) }, color = color, modifier = Modifier.fillMaxWidth())
    Text(
        if (status.remaining >= 0) stringResource(R.string.expense_remaining, Money.format(status.remaining, currency, locale))
        else stringResource(R.string.expense_over_by, Money.format(-status.remaining, currency, locale)),
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

@Composable
private fun AlertBanner(event: BudgetAlertEvent, state: ExpensesState, categories: Map<Long, ExpenseCategoryEntity>, onDismiss: () -> Unit) {
    val name = event.budget.categoryId?.let { categoryName(categories[it]) } ?: stringResource(R.string.expense_budget_overall)
    val over = event.level == BudgetLevel.OVER
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = levelColor(event.level).copy(alpha = 0.18f))) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(
                    if (over) R.string.expense_alert_over_title else R.string.expense_alert_warning_title, name,
                ) + " " + stringResource(R.string.expense_alert_body, Money.format(event.status.spent, state.currency, appLocale()), Money.format(event.status.limit, state.currency, appLocale()), event.status.percent),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }
        }
    }
}

@Composable
private fun ExpenseRow(expense: ExpenseEntity, category: ExpenseCategoryEntity?, currency: String, onClick: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier, showDate: Boolean = false) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(12.dp).background(category?.let { Color(it.color) } ?: Color.Gray, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(expense.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                // In a category section the header already names the category, so the row shows the date instead.
                (if (showDate) shortDate(expense.dateDay) else categoryName(category)) + (if (expense.quantity > 1) " · ×${expense.quantity}" else "") +
                    (if (expense.receiptPath != null) " · " + stringResource(R.string.expense_receipt) else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(Money.format(expense.amountMinor, expense.currency, appLocale()), style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
    }
}

@Composable
private fun shortDate(day: Long): String = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("d MMM", appLocale()))

/** The choice between the two groupings of the month list. */
@Composable
private fun GroupingControl(selected: ExpenseGrouping, onSelect: (ExpenseGrouping) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        ExpenseGrouping.entries.reversed().forEachIndexed { index, option ->
            SegmentedButton(
                selected = selected == option,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, ExpenseGrouping.entries.size),
            ) {
                Text(stringResource(if (option == ExpenseGrouping.CATEGORY) R.string.expense_group_by_category else R.string.expense_group_by_date))
            }
        }
    }
}

/** The header of a section: the whole row folds or unfolds it. */
@Composable
private fun GroupHeader(
    group: ExpenseGroup,
    category: ExpenseCategoryEntity?,
    currency: String,
    collapsed: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = appLocale()
    val action = stringResource(if (collapsed) R.string.expense_group_expand else R.string.expense_group_collapse)
    Row(
        modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = onToggle).padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(if (collapsed) "▸" else "▾", style = MaterialTheme.typography.titleMedium)
        if (group.day != null) {
            Text(
                LocalDate.ofEpochDay(group.day).format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)).replaceFirstChar { it.uppercase() },
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
        } else {
            Box(Modifier.size(12.dp).background(category?.let { Color(it.color) } ?: Color.Gray, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(categoryName(category), style = MaterialTheme.typography.labelLarge)
                Text(
                    pluralStringResource(R.plurals.expense_group_count, group.expenses.size, group.expenses.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(Money.format(group.total, currency, locale), style = MaterialTheme.typography.labelLarge)
    }
}

/** A receipt read in the background: its state, and what the user can do with it. */
@Composable
internal fun PendingReceiptCard(
    pending: PendingReceipt,
    currency: String,
    file: java.io.File?,
    onOpen: () -> Unit,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (file != null) ReceiptThumbnail(file, onClick = onOpen)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(pendingReceiptStatus(pending, currency, appLocale()), style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    when (pending.state) {
                        PendingReceiptState.RUNNING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        PendingReceiptState.DONE -> OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.expense_pending_open)) }
                        PendingReceiptState.FAILED -> OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.expense_pending_retry)) }
                    }
                    TextButton(onClick = onDiscard) { Text(stringResource(R.string.expense_pending_discard)) }
                }
            }
        }
    }
}

/** The line of a pending receipt card: reading, what was found, or why it failed. */
@Composable
internal fun pendingReceiptStatus(pending: PendingReceipt, currency: String, locale: Locale): String = when (pending.state) {
    PendingReceiptState.RUNNING -> stringResource(R.string.expense_pending_running)
    PendingReceiptState.FAILED -> stringResource(R.string.expense_pending_failed, stringResource(receiptProblemRes(pending.problem ?: dev.pfongkye.ideas.expenses.ReceiptProblem.OTHER)))
    PendingReceiptState.DONE -> {
        val d = pending.draft
        val found = listOfNotNull(d?.title, d?.amountMinor?.let { Money.format(it, currency, locale) }).joinToString(" · ")
        if (found.isEmpty()) stringResource(R.string.expense_pending_done_empty) else stringResource(R.string.expense_pending_done, found)
    }
}
