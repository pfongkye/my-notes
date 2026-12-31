package dev.pfongkye.ideas.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.CategoryTotal
import dev.pfongkye.ideas.data.DayTotal
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.data.ImportException
import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.expenses.BarcodeScanner
import dev.pfongkye.ideas.expenses.ChartData
import dev.pfongkye.ideas.expenses.ExpenseCapture
import dev.pfongkye.ideas.expenses.ExpenseGrouping
import dev.pfongkye.ideas.expenses.ExpenseNotifier
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.HistoryItem
import dev.pfongkye.ideas.expenses.InventoryState
import dev.pfongkye.ideas.expenses.MonthRange
import dev.pfongkye.ideas.expenses.PendingReceipt
import dev.pfongkye.ideas.expenses.ReceiptAnalyser
import dev.pfongkye.ideas.expenses.ReceiptImport
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptOutcome
import dev.pfongkye.ideas.expenses.ReceiptProblem
import dev.pfongkye.ideas.expenses.ReceiptTypes
import dev.pfongkye.ideas.expenses.SpeechInput
import dev.pfongkye.ideas.expenses.CategoryPropagation
import dev.pfongkye.ideas.expenses.CategoryResult
import dev.pfongkye.ideas.expenses.ParserCategory
import dev.pfongkye.ideas.expenses.ProductSuggestion
import dev.pfongkye.ideas.expenses.categoryLabel
import dev.pfongkye.ideas.expenses.effectiveBudgets
import dev.pfongkye.ideas.expenses.bank.BankDraft
import dev.pfongkye.ideas.expenses.bank.BankMessage
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** What the expenses screens show for the selected month. Amounts are minor units. */
data class ExpensesState(
    val month: MonthRange = MonthRange.of(LocalDate.now()),
    val currency: String = "EUR",
    val categories: List<ExpenseCategoryEntity> = emptyList(),
    val expenses: List<ExpenseEntity> = emptyList(),
    val total: Long = 0,
    val byCategory: List<CategoryTotal> = emptyList(),
    val byDay: List<DayTotal> = emptyList(),
    /** Daily totals from the first day of the oldest month of the 6 month chart to the end of the selected month. */
    val trend: List<DayTotal> = emptyList(),
    /** Repeating budgets as stored, for the budgets screen. */
    val budgets: List<BudgetEntity> = emptyList(),
    /** Status of the overall budget of the month, or null when none is set. */
    val overall: BudgetStatus? = null,
    /** Status of the category budgets of the month by category id. */
    val categoryStatus: Map<Long, BudgetStatus> = emptyMap(),
    val history: List<HistoryItem> = emptyList(),
    /** Budgets that crossed a threshold in this session and were not dismissed yet: the in-app banner. */
    val alerts: List<BudgetAlertEvent> = emptyList(),
    val notificationsGranted: Boolean = true,
    /** True once an expense or a budget exists: their amounts are in the current currency, so it can no longer change. */
    val currencyLocked: Boolean = false,
    /** Receipts read in the background that are not saved as expenses yet, oldest first. */
    val pending: List<PendingReceipt> = emptyList(),
    /** Bank movements waiting for the user. Nothing here is an expense until confirmed. */
    val bankDrafts: List<BankDraftView> = emptyList(),
    /** Set after saving an expense that looks like the payment of bank drafts: the screen offers to link them. */
    val bankLinkOffer: BankLinkOffer? = null,
    /** The bank link as the card on the overview shows it. */
    val bankEntry: BankEntryState = BankEntryState(),
    /** Set after the user gave an expense a category that similar expenses do not have: the screen asks what to do. */
    val categoryPropagation: CategoryPropagation? = null,
    /** How the month list is split into sections, kept in the settings. */
    val grouping: ExpenseGrouping = ExpenseGrouping.DATE,
    /** Receipts that may be the payment of a bank line, best first. Empty when there is nothing to propose. */
    val receiptLinks: List<dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion> = emptyList(),
) {
    /** The categories the user can pick, parse into and set budgets for. [categories] also holds the removed ones, for display. */
    val activeCategories: List<ExpenseCategoryEntity> get() = categories.filter { !it.archived }

    /** [activeCategories] as the parsers need them. */
    val parserCategories: List<ParserCategory> get() = activeCategories.map { it.toParser() }
}

/** A bank draft with the saved expense it probably duplicates, or null. */
data class BankDraftView(val draft: BankDraft, val match: ExpenseEntity?)

/** What "Confirm all" did: the (draft, expense) pairs it created, to undo them, and how many drafts stay for review. */
data class ConfirmAllOutcome(val confirmed: List<Pair<Long, Long>>, val leftForReview: Int, val failed: Boolean = false)

/** A just saved expense ([expenseTitle]) and the bank drafts that may be its payment, closest date first. */
data class BankLinkOffer(val expenseId: Long, val expenseTitle: String, val drafts: List<BankDraft>)

fun ExpenseCategoryEntity.toParser() = ParserCategory(id, key, if (builtin) null else name)

/** The bank and category prompts of the screen, kept together to combine the flows. */
private data class BankExtras(val drafts: List<BankDraftView>, val offer: BankLinkOffer?, val entry: BankEntryState, val propagation: CategoryPropagation?)

/** The small flows combined into [ExpensesState] beside the month data. */
private data class Extras(val alerts: List<BudgetAlertEvent>, val currency: String, val expenseCount: Int, val pending: List<PendingReceipt>, val bank: BankExtras)

/** Month selection, totals, budgets and actions of the expenses module. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExpensesViewModel(application: Application) : AndroidViewModel(application) {
    private val repository: ExpenseRepository = (application as IdeasApp).container.expenses
    private val dao = repository.dao
    private val notifier = ExpenseNotifier(application)
    private val month = MutableStateFlow(MonthRange.of(LocalDate.now()))
    private val alerts = MutableStateFlow<List<BudgetAlertEvent>>(emptyList())
    private val currency = MutableStateFlow(repository.currency())
    private val container = (application as IdeasApp).container
    private val bank = container.bank
    private val grouping = MutableStateFlow(container.settings.expenseGrouping)
    private val linkOffer = MutableStateFlow<BankLinkOffer?>(null)
    private val propagation = MutableStateFlow<CategoryPropagation?>(null)
    private val syncMessage = MutableStateFlow<BankMessage?>(null)
    private val bankEntry = combine(container.bankSync.state, syncMessage) { s, message -> BankEntryState(s.connected, s.lastSyncAt, s.busy, message) }
    private val bankDrafts = bank.observeDrafts().map { list -> list.map { BankDraftView(it, it.matchExpenseId?.let { id -> repository.expense(id) }) } }

    init {
        // The card on the overview shows the stored link state, so read it once when the screen starts.
        container.bankSync.refresh()
    }

    /** Held household expenses waiting for review, for the banner. */
    val duplicateCount: StateFlow<Int> = container.duplicateReview.count()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val state: StateFlow<ExpensesState> = month.flatMapLatest { m ->
        val monthly = combine(dao.observeRange(m.startDay, m.endDay), dao.observeTotalsByCategory(m.startDay, m.endDay), dao.observeTotalsByDay(ChartData.firstDay(m), m.endDay)) { list, cats, trend ->
            Triple(list, cats, trend)
        }
        combine(monthly, dao.observeBudgets(), dao.observeCategories(), dao.observePurchasedItems(), combine(alerts, currency, dao.observeExpenseCount(), repository.observePending(), combine(bankDrafts, linkOffer, bankEntry, propagation, ::BankExtras), ::Extras)) { (list, cats, trend), budgets, categories, items, extras ->
            val (alertList, cur, expenseCount, pendingList, bankPair) = extras
            val effective = effectiveBudgets(budgets, m.key)
            val totals = cats.associate { it.categoryId to it.total }
            val total = cats.sumOf { it.total }
            ExpensesState(
                month = m,
                currency = cur,
                categories = categories,
                expenses = list,
                total = total,
                byCategory = cats,
                byDay = trend.filter { it.day in m },
                trend = trend,
                budgets = budgets,
                overall = effective.firstOrNull { it.categoryId == null }?.let { BudgetStatus(it.limitMinor, total, it.warnPercent) },
                categoryStatus = effective.filter { it.categoryId != null }.associate { it.categoryId!! to BudgetStatus(it.limitMinor, totals[it.categoryId] ?: 0, it.warnPercent) },
                history = items.map { HistoryItem(it.name, it.categoryId?.takeIf { id -> categories.any { c -> c.id == id && !c.archived } }) },
                alerts = alertList,
                notificationsGranted = notifier.hasPermission(),
                currencyLocked = expenseCount > 0 || budgets.isNotEmpty(),
                pending = pendingList,
                bankDrafts = bankPair.drafts,
                bankLinkOffer = bankPair.offer,
                bankEntry = bankPair.entry,
                categoryPropagation = bankPair.propagation,
            )
        }
    }.combine(grouping) { s, g -> s.copy(grouping = g) }
        .combine(container.receiptLinks.state) { s, links -> s.copy(receiptLinks = links) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ExpensesState(currency = currency.value, grouping = grouping.value))

    /**
     * The product inventory of the selected month and the forecast for the next one. Follows [month], like [state].
     * The top lists are read with the queries of the DAO each time the month rows change.
     */
    val inventory: StateFlow<InventoryState> = month.flatMapLatest { m ->
        combine(dao.observeProductMonths(InventoryState.firstDay(m), m.endDay), dao.observeProducts(), dao.observeBudgets(), dao.observeCategories(), currency) { rows, products, budgets, categories, cur ->
            val units = rows.filter { it.month == m.key }.map { it.unit }.distinct().sorted()
            InventoryState.build(
                month = m,
                currency = cur,
                categories = categories,
                products = products,
                rows = rows,
                lastPrices = dao.lastPrices(),
                topSpend = dao.topBySpend(m.startDay, m.endDay, TOP_PRODUCTS),
                topQuantity = units.associateWith { dao.topByQuantity(m.startDay, m.endDay, it, TOP_PRODUCTS) },
                budgets = budgets,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), InventoryState(month = month.value, currency = currency.value))

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            repository.sweepReceipts()
        }
    }

    /** Splits the month list by day or by category, and remembers the choice for the next start. */
    fun setGrouping(value: ExpenseGrouping) {
        container.settings.expenseGrouping = value
        grouping.value = value
    }

    fun previousMonth() = month.update { it.previous() }

    fun nextMonth() = month.update { it.next() }

    fun goToMonth(day: Long) = month.update { MonthRange.ofEpochDay(day) }

    /** Saves a new or edited expense, then alerts for the budgets it pushed over a threshold. */
    fun save(expense: ExpenseEntity, lines: List<ReceiptLine>? = null) {
        viewModelScope.launch {
            val before = categoryBefore(expense)
            val (id, events) = repository.saveWithId(expense, lines)
            notifyBudgetEvents(events)
            if (expense.id == 0L) offerBankLink(id)
            offerCategory(id, expense, before)
        }
    }

    /** The category the stored version of [expense] has, null for a new one. */
    private suspend fun categoryBefore(expense: ExpenseEntity): Long? = if (expense.id != 0L) repository.expense(expense.id)?.categoryId else null

    /**
     * Asks about similar expenses when the user set or changed the category of [saved]. A category the app filled in
     * by itself (the form left it empty) is not a choice of the user and asks nothing.
     */
    private suspend fun offerCategory(id: Long, saved: ExpenseEntity, before: Long?) {
        if (saved.categoryId == null || saved.categoryId == before) return
        propagation.value = repository.categoryPropagation(id)
    }

    fun dismissCategoryPropagation() {
        propagation.value = null
    }

    /** The user said yes: [categoryId] goes to [expenseIds] (the similar ones, and the saved one when it differs) and is remembered for the merchant. */
    fun applyCategoryPropagation(expenseIds: List<Long>, categoryId: Long) {
        val p = propagation.value ?: return
        propagation.value = null
        viewModelScope.launch { repository.applyCategory(expenseIds, categoryId, p.merchantKey) }
    }

    /** The user chose to leave the similar expenses as they are. */
    fun keepCategoriesAsIs() {
        val p = propagation.value ?: return
        propagation.value = null
        viewModelScope.launch { repository.rememberKeepAsIs(p.merchantKey, p.categoryId) }
    }

    /** Offers to link the just saved expense [id] to a bank draft that looks like its payment. Never links by itself. */
    private suspend fun offerBankLink(id: Long) {
        val saved = repository.expense(id)?.takeIf { it.source != ExpenseSource.BANK } ?: return
        val drafts = bank.draftsFor(saved)
        if (drafts.isNotEmpty()) linkOffer.value = BankLinkOffer(id, saved.title, drafts)
    }

    fun dismissLinkOffer() {
        linkOffer.value = null
    }

    /** The user chose a draft of the link offer: it becomes the payment of the expense. */
    fun linkBankDraft(draftId: Long, expenseId: Long) {
        linkOffer.value = null
        viewModelScope.launch { bank.link(draftId, expenseId) }
    }

    /** Saves the draft as a new expense with [expense], the form the user checked or edited. */
    fun confirmBankDraft(draftId: Long, expense: ExpenseEntity) {
        viewModelScope.launch {
            // The form was prefilled with this suggestion, so keeping it is not a choice of the user.
            val suggested = bank.draft(draftId)?.let { bank.suggestedCategory(it) }
            bank.confirm(draftId, expense)?.let { notifyBudgetEvents(it) } ?: return@launch
            bank.expenseIdOf(draftId)?.let { offerCategory(it, expense, suggested) }
        }
    }

    /**
     * Confirms every draft without a possible match at once. Drafts with a match stay, because they may be a purchase
     * already entered. Returns what the snackbar reports, or null when there was nothing to confirm.
     */
    suspend fun confirmAllBankDrafts(): ConfirmAllOutcome? {
        val drafts = state.value.bankDrafts
        val ids = drafts.filter { it.match == null }.map { it.draft.id }
        if (ids.isEmpty()) return null
        // A failed batch is rolled back whole; the screen shows a message instead of crashing.
        val result = try {
            bank.confirmAll(ids)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return ConfirmAllOutcome(emptyList(), drafts.size, failed = true)
        }
        notifyBudgetEvents(result.events)
        return ConfirmAllOutcome(result.confirmed, drafts.size - ids.size + result.skipped)
    }

    /** Undo of the snackbar of [confirmAllBankDrafts]. */
    fun undoConfirmAll(confirmed: List<Pair<Long, Long>>) {
        viewModelScope.launch { bank.undoConfirmAll(confirmed) }
    }

    /** The form values a draft starts from: bank amount, date and cleaned label. */
    fun bankPrefill(draft: BankDraft, suggestedCategoryId: Long? = null): ExpenseEntity = bank.prefill(draft, suggestedCategoryId)

    /** The category remembered for the merchant of [draft], read when its form opens so it reflects the latest answers. */
    suspend fun suggestedCategory(draft: BankDraft): Long? = bank.suggestedCategory(draft)

    /**
     * "Sync now" of the bank card. The controller keeps its result as a message of the Bank sync screen, so it is taken
     * from there and handed to this screen once, which shows it as a snackbar.
     */
    fun syncBank() {
        viewModelScope.launch {
            container.bankSync.syncNow()
            syncMessage.value = container.bankSync.state.value.message
            container.bankSync.dismissMessage()
        }
    }

    fun bankMessageShown() {
        syncMessage.value = null
    }

    fun dismissBankDraft(id: Long) {
        viewModelScope.launch { bank.dismiss(id) }
    }

    fun reopenBankDraft(id: Long) {
        viewModelScope.launch { bank.reopen(id) }
    }

    /** The product lines of a saved expense, for the edit sheet. */
    suspend fun linesOf(expenseId: Long): List<ReceiptLine> = repository.linesOf(expenseId)

    /** The products that receipt [lines] may be, to ask the user in the sheet. */
    suspend fun productSuggestions(lines: List<ReceiptLine?>): List<ProductSuggestion> = repository.suggestionsFor(lines)

    private suspend fun notifyBudgetEvents(events: List<BudgetAlertEvent>) {
        if (events.isEmpty()) return
        val categories = dao.categories()
        val resources = getApplication<Application>().resources
        events.forEach { event ->
            val name = event.budget.categoryId?.let { id -> categories.firstOrNull { it.id == id }?.let { categoryLabel(resources, it) } }
            notifier.notify(event, name, currency.value)
        }
        alerts.update { it.filter { old -> events.none { e -> e.budget.id == old.budget.id } } + events }
    }

    /** Product lines of the expenses just deleted, so that undo brings them back. */
    private val deletedLines = mutableMapOf<Long, List<ReceiptLine>>()

    /** The receipt info (payments, shop, bank link) of the expenses just deleted: the delete cascades to it, undo puts it back. */
    private val deletedInfo = mutableMapOf<Long, dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity>()

    fun delete(expense: ExpenseEntity) {
        viewModelScope.launch {
            repository.receiptInfo(expense.id)?.let { deletedInfo[expense.id] = it }
            deletedLines[expense.id] = repository.delete(expense)
        }
    }

    /** The undo time is over: deletes the receipt file of the expense. */
    fun finalizeDelete(expense: ExpenseEntity) {
        deletedLines.remove(expense.id)
        deletedInfo.remove(expense.id)
        viewModelScope.launch(Dispatchers.IO) { repository.finalizeDelete(expense) }
    }

    /**
     * Copies the image, PDF or text file at [uri] to the receipts folder. The extension of the stored file says what it
     * is, see [ReceiptKind]. A file of another type, a PDF that does not start like one, or a file over
     * [MediaFiles.MAX_IMPORT_BYTES] is refused and nothing is kept.
     */
    suspend fun importReceipt(uri: Uri): ReceiptImport = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val store = repository.receipts ?: return@withContext ReceiptImport.Refused(ReceiptProblem.OTHER)
        try {
            val ext = ReceiptTypes.extensionOf(MediaFiles.resolveMime(app, uri)) ?: return@withContext ReceiptImport.Refused(ReceiptProblem.UNSUPPORTED)
            val name = app.contentResolver.openInputStream(uri)?.use { store.import(it, ext) }
                ?: return@withContext ReceiptImport.Refused(ReceiptProblem.OTHER)
            if (ext == "pdf" && !ReceiptTypes.startsLikePdf(store.file(name))) {
                store.delete(name)
                return@withContext ReceiptImport.Refused(ReceiptProblem.UNSUPPORTED)
            }
            ReceiptImport.Added(name)
        } catch (e: ImportException) {
            ReceiptImport.Refused(ReceiptProblem.TOO_LARGE)
        } catch (e: Exception) {
            ReceiptImport.Refused(ReceiptProblem.OTHER)
        }
    }

    /** Deletes a receipt that was added in a sheet that was then closed without saving. */
    fun discardReceipt(name: String) {
        viewModelScope.launch(Dispatchers.IO) { repository.receipts?.delete(name) }
    }

    fun receiptFile(name: String?): File? = repository.receipts?.file(name)

    private val receiptAnalyser by lazy {
        val container = (getApplication<Application>() as IdeasApp).container
        ReceiptAnalyser(reader = container::imageReader, language = { container.settings.speechLanguageTag }, lineExtractor = container::receiptLineExtractor, tempDir = getApplication<Application>().cacheDir, knownProducts = repository::knownProducts)
    }

    /**
     * Reads the receipt file [name] with the image reader of the providers settings and returns the draft found in it.
     * Sends the image to a provider only when the settings say so. Nothing is saved.
     */
    suspend fun analyseReceipt(name: String?, today: LocalDate, history: List<HistoryItem>, digits: Int, categories: List<ParserCategory>? = null): ReceiptOutcome {
        val file = receiptFile(name) ?: return ReceiptOutcome.Failed(ReceiptProblem.OTHER)
        return receiptAnalyser.analyse(file, today, history, digits, categories)
    }

    private val scheduler get() = (getApplication<Application>() as IdeasApp).container.receiptAnalysis

    /** The pending receipt a notification asked to open. Cleared once the screen showed it. */
    private val openRequest = MutableStateFlow<String?>(null)
    val openPendingRequest: StateFlow<String?> = openRequest

    fun requestOpenPending(id: String?) {
        openRequest.value = id
    }

    fun pendingOpened(id: String) {
        openRequest.update { if (it == id) null else it }
        notifier.cancelReceipt(id)
    }

    /**
     * Keeps the receipt file [name] as a draft and reads it in the background (WorkManager), so that leaving the app
     * does not stop the reading. Returns the id of the draft, which the Expenses screen lists until it is saved or discarded.
     */
    suspend fun startReading(name: String): String {
        val pending = repository.createPending(name)
        scheduler.enqueue(pending.id)
        return pending.id
    }

    /** Checks the watched receipt folder, once per process. Called when the expenses module comes to the foreground. */
    suspend fun scanReceiptFolderOnOpen() {
        val app = getApplication<Application>()
        // The list of receipts to link is also refreshed when the module opens.
        runCatching { (app as IdeasApp).container.receiptLinks.refresh() }
        val result = (app as IdeasApp).container.receiptFolder.scanOnAppOpen()
        val summary = (result as? dev.pfongkye.ideas.expenses.imports.ScanResult.Done)?.summary ?: return
        if (summary.imported > 0) {
            val text = app.resources.getQuantityString(R.plurals.receipt_import_imported, summary.imported, summary.imported)
            android.widget.Toast.makeText(app, text, android.widget.Toast.LENGTH_LONG).show()
        }
    }

    /** The watched receipt folder: its state for the settings and the actions behind the buttons. */
    val receiptFolder: StateFlow<dev.pfongkye.ideas.expenses.imports.ReceiptFolderState> get() = container.receiptFolder.state

    fun pickReceiptFolder(treeUri: String) = container.receiptFolder.pick(treeUri)

    fun clearReceiptFolder() = container.receiptFolder.clear()

    fun setReceiptFolderAuto(enabled: Boolean) = container.receiptFolder.setAuto(enabled)

    fun checkReceiptFolderNow() {
        viewModelScope.launch { container.receiptFolder.checkNow() }
    }

    /** The receipt details of a saved expense: payments, store and link, or null when it has none. */
    suspend fun receiptInfo(expenseId: Long): dev.pfongkye.ideas.data.ExpenseReceiptInfoEntity? = repository.receiptInfo(expenseId)

    /** Links the receipt of [suggestion] to the movement [bankTxId] after the user said yes. Returns what happened for the message. */
    suspend fun linkReceipt(suggestion: dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion, bankTxId: Long): Boolean {
        val outcome = container.receiptLinks.link(suggestion, bankTxId)
        if (outcome is dev.pfongkye.ideas.expenses.links.LinkOutcome.Linked) notifyBudgetEvents(outcome.events)
        return outcome is dev.pfongkye.ideas.expenses.links.LinkOutcome.Linked
    }

    /** "Not this one": the pair is not proposed again. */
    fun rejectReceiptLink(suggestion: dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion, bankTxId: Long) {
        viewModelScope.launch { container.receiptLinks.reject(suggestion, bankTxId) }
    }

    fun unlinkReceipt(expenseId: Long) {
        viewModelScope.launch { container.receiptLinks.unlink(expenseId) }
    }

    /** Reads the receipt of a saved expense again in the background. The products are replaced when the reading finds some. */
    fun rereadExpense(expenseId: Long) = scheduler.enqueueReread(expenseId)

    /** Whether the receipt of the saved expense is being read again. */
    fun rereading(expenseId: Long): kotlinx.coroutines.flow.Flow<Boolean> = scheduler.rereading(expenseId)

    /** Reads a failed receipt again in the background. */
    fun retryReading(id: String) {
        viewModelScope.launch { scheduler.retry(id) }
    }

    /** Removes a draft and its file, and stops its reading. */
    fun discardPending(id: String) {
        scheduler.cancel(id)
        notifier.cancelReceipt(id)
        viewModelScope.launch(Dispatchers.IO) { repository.discardPending(id) }
    }

    /** Saves the checked draft as an expense and removes it from the receipts to check. */
    fun completePending(id: String, expense: ExpenseEntity, lines: List<ReceiptLine>? = null) {
        scheduler.cancel(id)
        notifier.cancelReceipt(id)
        viewModelScope.launch {
            val (expenseId, events) = repository.completePendingWithId(id, expense, lines)
            notifyBudgetEvents(events)
            offerBankLink(expenseId)
            offerCategory(expenseId, expense, null)
        }
    }

    fun capture(speech: SpeechInput, scanner: BarcodeScanner) = ExpenseCapture(speech, scanner, repository::itemByBarcode)

    fun undoDelete(expense: ExpenseEntity) {
        viewModelScope.launch { repository.restore(expense, deletedLines.remove(expense.id).orEmpty(), deletedInfo.remove(expense.id)) }
    }

    fun dismissAlert(event: BudgetAlertEvent) = alerts.update { list -> list.filter { it.budget.id != event.budget.id || it.level != event.level } }

    private fun labelOf(): (ExpenseCategoryEntity) -> String {
        val resources = getApplication<Application>().resources
        return { categoryLabel(resources, it) }
    }

    /** Adds, renames or removes a category and reports the outcome (validation errors included) to [onResult]. */
    fun addCategory(name: String, onResult: (CategoryResult) -> Unit) {
        viewModelScope.launch { onResult(repository.addCategory(name, labelOf())) }
    }

    fun renameCategory(id: Long, name: String, onResult: (CategoryResult) -> Unit) {
        viewModelScope.launch { onResult(repository.renameCategory(id, name, labelOf())) }
    }

    fun removeCategory(id: Long, onResult: (CategoryResult) -> Unit) {
        viewModelScope.launch { onResult(repository.removeCategory(id)) }
    }

    fun setBudget(categoryId: Long?, limitMinor: Long?, warnPercent: Int) {
        viewModelScope.launch { repository.setBudget(categoryId, limitMinor, warnPercent) }
    }

    /** Changes the currency of new entries. Refused once expenses or budgets exist, since their amounts keep the old currency. */
    fun setCurrency(code: String) {
        if (state.value.currencyLocked) return
        (getApplication<Application>() as IdeasApp).container.settings.expenseCurrency = code
        currency.value = code
    }

    /** Gives a product a new name. The screen shows the outcome through the [inventory] flow, a blank name changes nothing. */
    fun renameProduct(id: Long, name: String) {
        viewModelScope.launch { repository.renameProduct(id, name) }
    }

    /** Merges [sourceId] into [targetId]: past and later purchases of the source count for the target. */
    fun mergeProducts(sourceId: Long, targetId: Long) {
        viewModelScope.launch { repository.mergeProducts(sourceId, targetId) }
    }

    fun setProductCategory(id: Long, categoryId: Long?) {
        viewModelScope.launch { repository.setProductCategory(id, categoryId) }
    }

    fun setProductBarcode(id: Long, barcode: String?) {
        viewModelScope.launch { repository.setProductBarcode(id, barcode) }
    }

    /**
     * Deletes all the data of the module (Settings > Modules). The deletion does not propagate to a household, so
     * [leaveHousehold] forgets the household key (the sync tables were already cleared by the repository).
     */
    fun deleteAll(leaveHousehold: suspend () -> Unit = { container.household.leave() }, onDone: () -> Unit) {
        viewModelScope.launch {
            repository.deleteAll()
            leaveHousehold()
            // The bank link goes with the data: session, key, periodic work and the sync settings.
            try {
                container.bankSync.disconnect(deleteKey = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // The data is deleted anyway; a session that could not be ended expires on its own.
            }
            alerts.value = emptyList()
            linkOffer.value = null
            propagation.value = null
            onDone()
        }
    }
}

private const val TOP_PRODUCTS = 5
