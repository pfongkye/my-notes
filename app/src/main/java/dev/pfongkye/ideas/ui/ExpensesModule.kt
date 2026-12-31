package dev.pfongkye.ideas.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.ReceiptLine

/** The expenses module: the month overview, the budgets screen or the categories screen. */
@Composable
fun ExpensesModule(viewModel: ExpensesViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val openRequest by viewModel.openPendingRequest.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.scanReceiptFolderOnOpen() }
    var budgetsOpen by rememberSaveable { mutableStateOf(false) }
    var categoriesOpen by rememberSaveable { mutableStateOf(false) }
    var inventoryOpen by rememberSaveable { mutableStateOf(false) }
    var bankOpen by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var householdOpen by rememberSaveable { mutableStateOf(false) }
    var duplicatesOpen by rememberSaveable { mutableStateOf(false) }
    var receiptLinksOpen by rememberSaveable { mutableStateOf(false) }
    val folder by viewModel.receiptFolder.collectAsStateWithLifecycle()
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { viewModel.pickReceiptFolder(it.toString()) }
    }
    val duplicateCount by viewModel.duplicateCount.collectAsStateWithLifecycle()
    // The expense a search result asked to open: ExpensesHome opens its edit sheet once its month is shown.
    var openExpenseRequest by rememberSaveable { mutableStateOf<Long?>(null) }
    // Alerts come as notifications. Ask for the permission once, the in-app banner works without it.
    var askedForNotifications by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    // A receipt is read in the background and announced by a notification, so ask as soon as one is being read.
    val readingReceipt = state.pending.any { it.state == PendingReceiptState.RUNNING }
    LaunchedEffect(readingReceipt, state.notificationsGranted) {
        if (readingReceipt && !state.notificationsGranted && !askedForNotifications) {
            askedForNotifications = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val save: (ExpenseEntity, List<ReceiptLine>) -> Unit = { expense, lines ->
        if (!state.notificationsGranted && !askedForNotifications && state.budgets.isNotEmpty()) {
            askedForNotifications = true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        viewModel.save(expense, lines)
    }
    // A notification asked for a draft: show the overview that lists it.
    if (openRequest != null && (budgetsOpen || categoriesOpen || inventoryOpen || bankOpen || searchOpen || householdOpen || duplicatesOpen || receiptLinksOpen)) {
        budgetsOpen = false
        categoriesOpen = false
        inventoryOpen = false
        bankOpen = false
        searchOpen = false
        householdOpen = false
        duplicatesOpen = false
        receiptLinksOpen = false
    }
    if (receiptLinksOpen) {
        BackHandler { receiptLinksOpen = false }
        ReceiptLinksScreen(
            suggestions = state.receiptLinks,
            currency = state.currency,
            onLink = viewModel::linkReceipt,
            onReject = viewModel::rejectReceiptLink,
            onBack = { receiptLinksOpen = false },
        )
    } else if (duplicatesOpen) {
        BackHandler { duplicatesOpen = false }
        DuplicatesRoute(onBack = { duplicatesOpen = false })
    } else if (householdOpen) {
        BackHandler { householdOpen = false }
        HouseholdRoute(onBack = { householdOpen = false }, onOpenDuplicates = { householdOpen = false; duplicatesOpen = true })
    } else if (searchOpen) {
        BackHandler { searchOpen = false }
        val search: ExpenseSearchViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
        val searchState by search.state.collectAsStateWithLifecycle()
        ExpenseSearchScreen(
            state = searchState,
            onQuery = search::setQuery,
            onDate = search::setDate,
            categories = state.activeCategories,
            onToggleCategory = search::toggleCategory,
            onClearCategories = search::clearCategories,
            onOpen = { hit ->
                val expenseId = hit.openExpenseId
                searchOpen = false
                if (expenseId == null) {
                    bankOpen = true
                } else {
                    viewModel.goToMonth(hit.dateDay)
                    openExpenseRequest = expenseId
                }
            },
            onAllowCloud = search::allowCloud,
            onKeepKeyword = search::keepKeywordOnly,
            onReindex = search::reindex,
            onRevokeCloud = search::revokeCloud,
            onBack = { searchOpen = false },
        )
    } else if (bankOpen) {
        BackHandler { bankOpen = false }
        BankSyncRoute(onBack = { bankOpen = false })
    } else if (inventoryOpen) {
        BackHandler { inventoryOpen = false }
        val inventory by viewModel.inventory.collectAsStateWithLifecycle()
        InventoryScreen(
            state = inventory,
            onPreviousMonth = viewModel::previousMonth,
            onNextMonth = viewModel::nextMonth,
            onRename = viewModel::renameProduct,
            onMerge = viewModel::mergeProducts,
            onSetCategory = viewModel::setProductCategory,
            onSetBarcode = viewModel::setProductBarcode,
            onBack = { inventoryOpen = false },
        )
    } else if (categoriesOpen) {
        BackHandler { categoriesOpen = false }
        CategoriesScreen(
            state = state,
            onAdd = viewModel::addCategory,
            onRename = viewModel::renameCategory,
            onRemove = viewModel::removeCategory,
            onBack = { categoriesOpen = false },
        )
    } else if (budgetsOpen) {
        BackHandler { budgetsOpen = false }
        BudgetsScreen(
            state = state,
            onSetBudget = viewModel::setBudget,
            onSetCurrency = viewModel::setCurrency,
            onBack = { budgetsOpen = false },
            receiptFolder = {
                ReceiptFolderSection(
                    state = folder,
                    onPick = { pickFolder.launch(null) },
                    onRemove = viewModel::clearReceiptFolder,
                    onCheckNow = viewModel::checkReceiptFolderNow,
                    onAuto = viewModel::setReceiptFolderAuto,
                )
            },
        )
    } else {
        ExpensesHome(
            state = state,
            onPreviousMonth = viewModel::previousMonth,
            onNextMonth = viewModel::nextMonth,
            onSave = save,
            onDelete = viewModel::delete,
            onUndoDelete = viewModel::undoDelete,
            onFinalizeDelete = viewModel::finalizeDelete,
            viewModel = viewModel,
            onGroupingChange = viewModel::setGrouping,
            onDismissAlert = viewModel::dismissAlert,
            onOpenBudgets = { budgetsOpen = true },
            onOpenCategories = { categoriesOpen = true },
            onOpenInventory = { inventoryOpen = true },
            onOpenBank = { bankOpen = true },
            onOpenSearch = { searchOpen = true },
            onOpenHousehold = { householdOpen = true },
            duplicateCount = duplicateCount,
            onOpenDuplicates = { duplicatesOpen = true },
            onOpenReceiptLinks = { receiptLinksOpen = true },
            onLinkReceipt = viewModel::linkReceipt,
            openExpenseRequest = openExpenseRequest,
            onExpenseRequestHandled = { openExpenseRequest = null },
            openPendingRequest = openRequest,
            onCompletePending = viewModel::completePending,
        )
    }
}
