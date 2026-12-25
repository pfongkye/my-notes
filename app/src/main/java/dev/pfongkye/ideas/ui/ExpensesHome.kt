package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.BudgetLevel
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.Money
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

/** The month overview: month header, summary, budget alerts, items bought before and the list grouped by day. */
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
    onBuyAgain: (dev.pfongkye.ideas.data.PurchasedItemEntity) -> Unit = {},
    onDismissAlert: (BudgetAlertEvent) -> Unit = {},
    onOpenBudgets: () -> Unit = {},
    onOpenCategories: () -> Unit = {},
    onOpenInventory: () -> Unit = {},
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
    val editing = state.expenses.firstOrNull { it.id == editingId }
    val deletedMessage = stringResource(R.string.expense_deleted)
    val undoLabel = stringResource(R.string.action_undo)
    val locale = appLocale()
    val categories = state.categories.associateBy { it.id }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.module_expenses_title)) },
                actions = {
                    TextButton(onClick = onOpenInventory) { Text(stringResource(R.string.inventory_title)) }
                    TextButton(onClick = onOpenCategories) { Text(stringResource(R.string.expense_categories)) }
                    TextButton(onClick = onOpenBudgets) { Text(stringResource(R.string.expense_budgets)) }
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
            if (state.items.isNotEmpty()) {
                item {
                    Text(stringResource(R.string.expense_bought_before), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.expense_bought_before_hint), style = MaterialTheme.typography.bodySmall)
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(state.items, key = { it.key }) { item ->
                            AssistChip(
                                onClick = { onBuyAgain(item) },
                                label = { Text("${item.name} · ${Money.format(item.lastUnitPrice, state.currency, locale)}") },
                            )
                        }
                    }
                }
            }
            if (state.expenses.isEmpty()) {
                item { Text(stringResource(R.string.expense_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp)) }
            }
            val byDay = state.expenses.groupBy { it.dateDay }
            byDay.forEach { (day, list) ->
                item(key = "day-$day") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)).replaceFirstChar { it.uppercase() },
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(Money.format(list.sumOf { it.amountMinor }, state.currency, locale), style = MaterialTheme.typography.labelLarge)
                    }
                }
                items(list, key = { it.id }) { expense ->
                    ExpenseRow(
                        expense = expense,
                        category = categories[expense.categoryId],
                        currency = state.currency,
                        onClick = { editingId = expense.id; sheetOpen = true },
                        onDelete = {
                            onDelete(expense)
                            scope.launch {
                                snackbar.currentSnackbarData?.dismiss()
                                val result = snackbar.showSnackbar(deletedMessage, undoLabel, duration = SnackbarDuration.Long)
                                if (result == SnackbarResult.ActionPerformed) onUndoDelete(expense) else onFinalizeDelete(expense)
                            }
                        },
                    )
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
            onSave = { expense, lines -> onSave(expense, lines); sheetOpen = false; editingId = null },
            onSavePending = { id, expense, lines -> onCompletePending(id, expense, lines); sheetOpen = false; openPendingId = null },
            onDismiss = { sheetOpen = false; editingId = null; openPendingId = null },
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
private fun ExpenseRow(expense: ExpenseEntity, category: ExpenseCategoryEntity?, currency: String, onClick: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(12.dp).background(category?.let { Color(it.color) } ?: Color.Gray, CircleShape))
        Column(Modifier.weight(1f)) {
            Text(expense.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                categoryName(category) + (if (expense.quantity > 1) " · ×${expense.quantity}" else "") +
                    (if (expense.receiptPath != null) " · " + stringResource(R.string.expense_receipt) else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(Money.format(expense.amountMinor, expense.currency, appLocale()), style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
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
