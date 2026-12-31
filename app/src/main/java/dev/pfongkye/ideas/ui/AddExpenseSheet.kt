package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.data.PurchasedItemEntity
import dev.pfongkye.ideas.expenses.CategoryMatcher
import dev.pfongkye.ideas.expenses.ExpenseDraft
import dev.pfongkye.ideas.expenses.ReceiptImport
import dev.pfongkye.ideas.expenses.ProductNormaliser
import dev.pfongkye.ideas.expenses.ProductSuggestion
import kotlinx.coroutines.delay
import dev.pfongkye.ideas.expenses.ReceiptLine
import dev.pfongkye.ideas.expenses.ReceiptLineForm
import dev.pfongkye.ideas.expenses.ReceiptOutcome
import dev.pfongkye.ideas.expenses.ReceiptProblem
import dev.pfongkye.ideas.expenses.ScanOutcome
import dev.pfongkye.ideas.expenses.SpeechFailure
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.expenses.ExpenseTextParser
import dev.pfongkye.ideas.expenses.Money
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** How long the line names rest before the "Same as X?" query runs. */
private const val SUGGESTION_DEBOUNCE_MS = 300L

/**
 * Adds an expense by typing a line such as "water 1.50", or edits [editing]. The line is read as it is typed and fills
 * the fields below it. A field the user changed by hand is not overwritten again. The fields stay editable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddExpenseSheet(
    state: ExpensesState,
    editing: ExpenseEntity?,
    /** Gives the sheet voice, barcode scan and receipts. Null: text entry only. */
    viewModel: ExpensesViewModel? = null,
    onSave: (ExpenseEntity, List<ReceiptLine>) -> Unit,
    onDismiss: () -> Unit,
    /** The receipt read in the background this sheet starts from (opened from the list or a notification). */
    fromPendingId: String? = null,
    /** Saves the expense and removes the pending receipt [fromPendingId] or the one started in this sheet. */
    onSavePending: (String, ExpenseEntity, List<ReceiptLine>) -> Unit = { _, expense, lines -> onSave(expense, lines) },
    /** Adds an item bought before again, today at its last price. The sheet closes after it. */
    onBuyAgain: (PurchasedItemEntity) -> Unit = {},
) {
    val today = remember { LocalDate.now() }
    val digits = Money.digitsOf(state.currency)
    var line by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf(editing?.let { Money.plain(it.amountMinor, digits) } ?: "") }
    var title by rememberSaveable { mutableStateOf(editing?.title ?: "") }
    var quantityText by rememberSaveable { mutableStateOf((editing?.quantity ?: 1).toString()) }
    var categoryId by rememberSaveable { mutableStateOf(editing?.categoryId) }
    var dateDay by rememberSaveable { mutableStateOf(editing?.dateDay ?: today.toEpochDay()) }
    var amountTouched by rememberSaveable { mutableStateOf(editing != null) }
    var titleTouched by rememberSaveable { mutableStateOf(editing != null) }
    var categoryTouched by rememberSaveable { mutableStateOf(editing != null) }
    var dateTouched by rememberSaveable { mutableStateOf(editing != null) }
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var understood by rememberSaveable { mutableStateOf(true) }
    var voiced by rememberSaveable { mutableStateOf(false) }
    var barcode by rememberSaveable { mutableStateOf(editing?.barcode) }
    var newCode by rememberSaveable { mutableStateOf(false) }
    // The pending receipt that owns the receipt file: it is read in the background and kept when the sheet closes.
    var pendingId by rememberSaveable { mutableStateOf(fromPendingId) }
    var receiptPath by rememberSaveable { mutableStateOf(editing?.receiptPath ?: state.pending.firstOrNull { it.id == fromPendingId }?.receiptPath) }
    var appliedId by rememberSaveable { mutableStateOf<String?>(null) }
    val live = state.pending.firstOrNull { it.id == pendingId }
    // The sheet can open before the pending list has the row: take its file once it arrives.
    LaunchedEffect(live?.receiptPath) { if (receiptPath == null) receiptPath = live?.receiptPath }
    var viewingReceipt by rememberSaveable { mutableStateOf(false) }
    var discarding by rememberSaveable { mutableStateOf(false) }
    // Not saved: after the activity was recreated the analysis is gone, and the button offers it again.
    var analysing by remember { mutableStateOf(false) }
    var receiptNote by remember { mutableStateOf<String?>(null) }
    // The products of the receipt. Not saved: they come back from the pending draft or the stored expense after a recreation.
    val lineForms = remember { mutableStateListOf<ReceiptLineForm>() }
    var linesTouched by remember { mutableStateOf(false) }
    // "Same as <product>?" questions for lines that look like a known product. A rejected key is not asked again in this sheet.
    var suggestions by remember { mutableStateOf<List<ProductSuggestion>>(emptyList()) }
    val rejectedKeys = remember { mutableStateListOf<String>() }
    // Suggestions the user accepted: line key -> product. They are written (link and alias) only when the expense is saved.
    val accepted = remember { mutableStateMapOf<String, ProductSuggestion>() }
    // The stored lines of an expense being edited are read asynchronously: saving before that would replace them with nothing.
    var linesLoaded by remember(editing?.id) { mutableStateOf(editing == null || viewModel == null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capture = remember(viewModel) {
        viewModel?.capture(
            SystemSpeechInput(
                context,
                languageTag = { (context.applicationContext as IdeasApp).container.settings.speechLanguageTag },
                allowNetwork = { !(context.applicationContext as IdeasApp).container.settings.onDeviceOnly },
            ),
            GmsBarcodeScannerAdapter(context),
        )
    }

    fun read(text: String) {
        line = text
        val draft = ExpenseTextParser.parse(text, today, state.history, digits, state.parserCategories)
        understood = text.isBlank() || draft.amountMinor != null
        if (!amountTouched) amountText = draft.amountMinor?.let { Money.plain(it, digits) } ?: ""
        if (!titleTouched) title = draft.title ?: ""
        if (draft.quantity != null) quantityText = draft.quantity.toString() else if (!amountTouched) quantityText = "1"
        if (!categoryTouched) {
            categoryId = draft.categoryId ?: draft.categoryKey?.let { key -> state.activeCategories.firstOrNull { it.key == key }?.id }
        }
        if (!dateTouched) dateDay = (draft.date ?: today).toEpochDay()
    }

    val voiceMessages = SpeechFailure.entries.associateWith { stringResource(speechFailureRes(it)) }
    val dictation = rememberDictation(
        capture,
        onText = { heard ->
            // The user asked to fill the form again by voice: the new phrase replaces what was read before.
            amountTouched = false; titleTouched = false; categoryTouched = false; dateTouched = false
            voiced = true
            read(heard)
        },
        onFailure = { reason -> showToast(context, voiceMessages.getValue(reason)) },
        languageTag = { (context.applicationContext as IdeasApp).container.settings.speechLanguageTag },
    )
    val scanFailed = stringResource(R.string.expense_scan_failed)
    fun scan() {
        val c = capture ?: return
        scope.launch {
            when (val outcome = c.scan()) {
                is ScanOutcome.Known -> {
                    barcode = outcome.code
                    newCode = false
                    title = outcome.item.name; titleTouched = true
                    amountText = Money.plain(outcome.item.lastUnitPrice, digits); amountTouched = true
                    quantityText = "1"
                    outcome.item.categoryId?.let { categoryId = it; categoryTouched = true }
                }
                is ScanOutcome.Unknown -> {
                    barcode = outcome.code
                    newCode = true
                }
                ScanOutcome.Cancelled -> Unit
                ScanOutcome.Failed -> showToast(context, scanFailed)
            }
        }
    }
    val receiptFailed = stringResource(R.string.expense_receipt_failed)
    val receiptImportTooLarge = stringResource(R.string.expense_receipt_import_too_large)
    val receiptProblems = ReceiptProblem.entries.associateWith { stringResource(receiptProblemRes(it)) }
    val receiptRead = stringResource(R.string.expense_receipt_read)
    val receiptNothing = stringResource(R.string.expense_receipt_nothing)
    val noProducts = stringResource(R.string.expense_receipt_no_products)

    /** Puts what the reading found in the fields the user did not touch (or left empty). Returns whether a field was filled. */
    fun fill(draft: ExpenseDraft): Boolean {
        var filled = false
        if (draft.amountMinor != null && (!amountTouched || amountText.isBlank())) {
            amountText = Money.plain(draft.amountMinor, digits); amountTouched = true; understood = true; filled = true
        }
        if (draft.title != null && (!titleTouched || title.isBlank())) {
            title = draft.title; titleTouched = true; filled = true
        }
        val category = CategoryMatcher.activeId(draft.categoryId, state.parserCategories) ?: draft.categoryKey?.let { key -> state.activeCategories.firstOrNull { it.key == key }?.id }
        if (category != null && (!categoryTouched || categoryId == null)) {
            categoryId = category; categoryTouched = true; filled = true
        }
        if (draft.date != null && !dateTouched) {
            dateDay = draft.date.toEpochDay(); dateTouched = true; filled = true
        }
        return filled
    }

    // The lines of the expense being edited, or of the pending draft once it is read, unless the user already changed them.
    LaunchedEffect(editing?.id) {
        val id = editing?.id ?: return@LaunchedEffect
        if (!linesTouched && lineForms.isEmpty()) viewModel?.linesOf(id)?.let { stored -> lineForms.addAll(stored.map { ReceiptLineForm.of(it, digits) }) }
        linesLoaded = true
    }
    // Only a change of a line name can change a suggestion, so quantity and price edits do not rerun it; typing is debounced.
    val suggestionNames = lineForms.map { it.name }
    LaunchedEffect(viewModel, suggestionNames) {
        delay(SUGGESTION_DEBOUNCE_MS)
        suggestions = viewModel?.productSuggestions(lineForms.map { it.toLine(digits) }).orEmpty()
    }
    // Keyed on the lines too: the lines and the state come from two flows, so DONE may be seen before its lines.
    LaunchedEffect(live?.id, live?.state, live?.lines) {
        val done = live?.takeIf { it.state == PendingReceiptState.DONE } ?: return@LaunchedEffect
        if (!linesTouched && lineForms.isEmpty()) lineForms.addAll(done.lines.map { ReceiptLineForm.of(it, digits) })
    }

    // A saved expense whose own receipt is read again runs in the background (WorkManager), not in this sheet.
    val rereadInBackground = editing != null && viewModel != null && receiptPath != null && receiptPath == editing.receiptPath
    var rereading by remember { mutableStateOf(false) }
    LaunchedEffect(editing?.id, rereadInBackground) {
        val id = editing?.id?.takeIf { rereadInBackground } ?: return@LaunchedEffect
        var wasRunning = false
        viewModel?.rereading(id)?.collect { running ->
            rereading = running
            // The reading ended while the sheet is open: show the products it stored, unless the user changed them.
            if (wasRunning && !running && !linesTouched) {
                val stored = viewModel.linesOf(id)
                lineForms.clear()
                lineForms.addAll(stored.map { ReceiptLineForm.of(it, digits) })
            }
            wasRunning = running
        }
    }

    // The background reading finished: fill the form once. Categories may load after the sheet opens, so wait for them.
    LaunchedEffect(live?.id, live?.state, state.categories.isEmpty()) {
        val done = live?.takeIf { it.state == PendingReceiptState.DONE && appliedId != it.id && state.categories.isNotEmpty() } ?: return@LaunchedEffect
        appliedId = done.id
        done.draft?.let { receiptNote = if (fill(it)) receiptRead else receiptNothing }
    }

    /** Reads the receipt of an expense being edited here and fills the fields the user did not touch (or left empty). Failures leave the form as it is. */
    fun analyse(name: String) {
        val vm = viewModel ?: return
        if (analysing) return
        analysing = true
        receiptNote = null
        scope.launch {
            val outcome = try {
                vm.analyseReceipt(name, today, state.history, digits, state.parserCategories)
            } finally {
                analysing = false
            }
            when (outcome) {
                is ReceiptOutcome.Failed -> receiptNote = receiptProblems.getValue(outcome.problem)
                is ReceiptOutcome.Read -> {
                    receiptNote = if (fill(outcome.draft)) receiptRead else receiptNothing
                    // A new reading replaces the products. One that found none keeps the ones already there.
                    if (outcome.lines.isNotEmpty()) {
                        lineForms.clear()
                        lineForms.addAll(outcome.lines.map { ReceiptLineForm.of(it, digits) })
                        linesTouched = true
                    } else if (lineForms.isEmpty()) {
                        receiptNote = receiptNote + " " + noProducts
                    }
                }
            }
        }
    }
    val attach = rememberAttachActions { uris ->
        val vm = viewModel ?: return@rememberAttachActions
        scope.launch {
            val imported = uris.firstOrNull()?.let { vm.importReceipt(it) }
            val name = (imported as? ReceiptImport.Added)?.name
            if (name == null) {
                showToast(context, if ((imported as? ReceiptImport.Refused)?.problem == ReceiptProblem.TOO_LARGE) receiptImportTooLarge else receiptFailed)
            } else if (editing == null) {
                // A new entry: the reading runs in the background and survives leaving the app.
                pendingId?.let(vm::discardPending) ?: receiptPath?.let(vm::discardReceipt)
                if (!linesTouched) lineForms.clear()
                receiptPath = name
                receiptNote = null
                appliedId = null
                pendingId = vm.startReading(name)
            } else {
                receiptPath?.takeIf { it != editing.receiptPath }?.let(vm::discardReceipt)
                receiptPath = name
                analyse(name)
            }
        }
    }
    fun close() {
        // A receipt added in this sheet and not saved is not kept, unless a pending receipt owns it: that one stays in the list.
        if (pendingId == null) receiptPath?.takeIf { it != editing?.receiptPath }?.let { viewModel?.discardReceipt(it) }
        onDismiss()
    }

    // Data typed or read into the form and not saved. A swipe down, a tap outside or Back then asks first.
    val dirty = if (editing == null) {
        line.isNotBlank() || amountText.isNotBlank() || title.isNotBlank() || (receiptPath != null && pendingId == null) || barcode != null || categoryTouched || dateTouched || lineForms.isNotEmpty()
    } else {
        Money.parse(amountText, digits) != editing.amountMinor || title != editing.title || quantityText != editing.quantity.toString() ||
            categoryId != editing.categoryId || dateDay != editing.dateDay || receiptPath != editing.receiptPath || barcode != editing.barcode || linesTouched
    }
    val dirtyNow by rememberUpdatedState(dirty)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        // A scroll in the form that drags the sheet down must not throw the entry away.
        confirmValueChange = { target -> target != SheetValue.Hidden || !dirtyNow },
    )
    fun requestClose() {
        if (dirty) discarding = true else close()
    }

    val amount = Money.parse(amountText, digits)
    ModalBottomSheet(onDismissRequest = ::requestClose, sheetState = sheetState) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(if (editing == null) R.string.expense_add else R.string.expense_edit),
                style = MaterialTheme.typography.titleMedium,
            )
            if (editing == null && fromPendingId == null && state.items.isNotEmpty()) {
                BoughtBeforeRow(state.items, state.currency) { item -> onBuyAgain(item); close() }
            }
            if (editing == null) {
                OutlinedTextField(
                    value = line,
                    onValueChange = { voiced = false; read(it) },
                    label = { Text(stringResource(R.string.expense_line_hint)) },
                    singleLine = true,
                    // A hint, not an error: while the line is typed there is no amount yet.
                    supportingText = { if (!understood) Text(stringResource(R.string.expense_not_understood)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (capture != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = dictation.toggle) {
                            Text(stringResource(if (dictation.listening) R.string.expense_voice_stop else R.string.expense_voice))
                        }
                        OutlinedButton(onClick = ::scan) { Text(stringResource(R.string.expense_scan)) }
                    }
                    if (!capture.listensOnDevice) {
                        Text(stringResource(R.string.expense_voice_network), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            barcode?.let { code ->
                Text(
                    stringResource(if (newCode) R.string.expense_scan_new else R.string.expense_scan_code, code),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it; amountTouched = true },
                    label = { Text(stringResource(R.string.expense_amount, state.currency)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = it.filter(Char::isDigit).take(3) },
                    label = { Text(stringResource(R.string.expense_quantity)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it; titleTouched = true },
                label = { Text(stringResource(R.string.expense_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.categories.filter { !it.archived || it.id == categoryId }, key = { it.id }) { category ->
                    FilterChip(
                        selected = categoryId == category.id,
                        onClick = { categoryId = category.id; categoryTouched = true },
                        label = { Text(categoryName(category)) },
                    )
                }
            }
            OutlinedButton(onClick = { pickingDate = true }, modifier = Modifier.fillMaxWidth()) {
                Text(LocalDate.ofEpochDay(dateDay).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)))
            }
            if (lineForms.isNotEmpty() || receiptPath != null) {
                ReceiptLinesEditor(
                    forms = lineForms,
                    onChange = { i, form -> lineForms[i] = form; linesTouched = true },
                    onRemove = { i -> lineForms.removeAt(i); linesTouched = true },
                    onAdd = { lineForms.add(ReceiptLineForm()); linesTouched = true },
                    amountMinor = amount?.takeIf { it > 0 },
                    currency = state.currency,
                    digits = digits,
                    suggestions = suggestions.filter { it.key !in rejectedKeys && it.key !in accepted }.associateBy { it.key },
                    onAcceptSuggestion = { s -> accepted[s.key] = s },
                    onRejectSuggestion = { s -> rejectedKeys.add(s.key) },
                    accepted = accepted.toMap(),
                    onUndoSuggestion = { s -> accepted.remove(s.key) },
                )
            }
            if (viewModel != null) {
                val file = viewModel.receiptFile(receiptPath)
                if (file != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ReceiptThumbnail(file, onClick = { viewingReceipt = true })
                        TextButton(onClick = {
                            if (pendingId != null) pendingId?.let(viewModel::discardPending) else receiptPath?.takeIf { it != editing?.receiptPath }?.let(viewModel::discardReceipt)
                            pendingId = null
                            receiptPath = null
                            receiptNote = null
                        }) { Text(stringResource(R.string.expense_receipt_remove)) }
                    }
                    if (live != null) {
                        when (live.state) {
                            PendingReceiptState.RUNNING -> {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    Text(stringResource(R.string.expense_receipt_reading), style = MaterialTheme.typography.bodySmall)
                                }
                                Text(stringResource(R.string.expense_receipt_background_hint), style = MaterialTheme.typography.bodySmall)
                            }
                            PendingReceiptState.FAILED -> {
                                Text(stringResource(receiptProblemRes(live.problem ?: ReceiptProblem.OTHER)), style = MaterialTheme.typography.bodySmall)
                                OutlinedButton(onClick = { viewModel.retryReading(live.id); appliedId = null }) { Text(stringResource(R.string.expense_pending_retry)) }
                            }
                            PendingReceiptState.DONE -> {
                                if (live.lines.isEmpty() && lineForms.isEmpty()) {
                                    Text(stringResource(R.string.expense_receipt_no_products), style = MaterialTheme.typography.bodySmall)
                                }
                                OutlinedButton(onClick = {
                                    // The new reading replaces the products of the previous one.
                                    lineForms.clear()
                                    linesTouched = false
                                    viewModel.retryReading(live.id)
                                    appliedId = null
                                }) { Text(stringResource(R.string.expense_receipt_analyse)) }
                            }
                        }
                    } else if (editing == null && pendingId == null && !analysing) {
                        OutlinedButton(onClick = { receiptPath?.let { name -> scope.launch { pendingId = viewModel.startReading(name); appliedId = null } } }) {
                            Text(stringResource(R.string.expense_receipt_analyse))
                        }
                    } else if (rereadInBackground) {
                        if (rereading) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Text(stringResource(R.string.expense_receipt_reading), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(stringResource(R.string.expense_reread_running), style = MaterialTheme.typography.bodySmall)
                        } else {
                            OutlinedButton(onClick = { editing?.id?.let(viewModel::rereadExpense) }) { Text(stringResource(R.string.expense_receipt_analyse)) }
                        }
                    } else if (analysing) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.expense_receipt_reading), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        OutlinedButton(onClick = { receiptPath?.let(::analyse) }) { Text(stringResource(R.string.expense_receipt_analyse)) }
                    }
                    receiptNote?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                } else {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = attach.takePhoto) { Text(stringResource(R.string.expense_receipt_photo)) }
                        OutlinedButton(onClick = attach.pickImages) { Text(stringResource(R.string.expense_receipt_pick)) }
                        OutlinedButton(onClick = attach.pickFiles) { Text(stringResource(R.string.expense_receipt_pick_file)) }
                    }
                }
            }
            val untitled = stringResource(R.string.expense_untitled)
            val invalidLines = ReceiptLineForm.invalidCount(lineForms, digits)
            if (invalidLines > 0) {
                Text(stringResource(R.string.expense_lines_invalid, invalidLines), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(
                enabled = amount != null && amount > 0 && linesLoaded && invalidLines == 0,
                onClick = {
                    val quantity = quantityText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val owner = pendingId?.takeIf { live != null }
                    val name = title.trim().ifEmpty { state.categories.firstOrNull { it.id == categoryId }?.let { c -> c.name } ?: untitled }
                    val result =
                        editing?.copy(
                            amountMinor = amount!!, title = name, quantity = quantity, categoryId = categoryId, dateDay = dateDay,
                            barcode = barcode, receiptPath = receiptPath,
                        )
                            ?: ExpenseEntity(
                                amountMinor = amount!!,
                                currency = state.currency,
                                categoryId = categoryId,
                                title = name,
                                dateDay = dateDay,
                                source = when {
                                    owner != null -> ExpenseSource.RECEIPT
                                    barcode != null -> ExpenseSource.BARCODE
                                    voiced -> ExpenseSource.VOICE
                                    else -> ExpenseSource.TEXT
                                },
                                barcode = barcode,
                                receiptPath = receiptPath,
                                quantity = quantity,
                                createdAt = System.currentTimeMillis(),
                            )
                    val lines = ReceiptLineForm.linesOf(lineForms, digits).map { line ->
                        accepted[ProductNormaliser.key(line.name)]?.let { line.copy(confirmedProductId = it.productId) } ?: line
                    }
                    if (owner != null) onSavePending(owner, result, lines) else onSave(result, lines)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.action_save)) }
        }
    }
    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            title = { Text(stringResource(R.string.expense_discard_title)) },
            text = { Text(stringResource(if (pendingId != null) R.string.expense_discard_message_pending else R.string.expense_discard_message)) },
            confirmButton = { TextButton(onClick = { discarding = false; close() }) { Text(stringResource(R.string.expense_discard_confirm)) } },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text(stringResource(R.string.expense_discard_keep)) } },
        )
    }
    if (viewingReceipt) {
        viewModel?.receiptFile(receiptPath)?.let { ReceiptViewer(it, onClose = { viewingReceipt = false }) }
    }
    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = LocalDate.ofEpochDay(dateDay).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { dateDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay(); dateTouched = true }
                    pickingDate = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text(stringResource(R.string.action_cancel)) } },
        ) { DatePicker(state = picker) }
    }
}

/**
 * The items bought before, as chips: a tap adds the item again today at its last price. It lives in the sheet of a new
 * expense because that is where the user decides what they bought; the month list is only for reading.
 */
@Composable
internal fun BoughtBeforeRow(items: List<PurchasedItemEntity>, currency: String, onBuyAgain: (PurchasedItemEntity) -> Unit) {
    val locale = appLocale()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.expense_bought_before), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.expense_bought_before_hint), style = MaterialTheme.typography.bodySmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(items, key = { it.key }) { item ->
                AssistChip(
                    onClick = { onBuyAgain(item) },
                    label = { Text("${item.name} · ${Money.format(item.lastUnitPrice, currency, locale)}") },
                )
            }
        }
    }
}
