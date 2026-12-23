package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.expenses.ScanOutcome
import dev.pfongkye.ideas.expenses.SpeechFailure
import kotlinx.coroutines.launch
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
    onSave: (ExpenseEntity) -> Unit,
    onDismiss: () -> Unit,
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
    var receiptPath by rememberSaveable { mutableStateOf(editing?.receiptPath) }
    var viewingReceipt by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capture = remember(viewModel) {
        viewModel?.capture(
            SystemSpeechInput(context) { (context.applicationContext as IdeasApp).container.settings.speechLanguageTag },
            GmsBarcodeScannerAdapter(context),
        )
    }

    fun read(text: String) {
        line = text
        val draft = ExpenseTextParser.parse(text, today, state.history, digits)
        understood = text.isBlank() || draft.amountMinor != null
        if (!amountTouched) amountText = draft.amountMinor?.let { Money.plain(it, digits) } ?: ""
        if (!titleTouched) title = draft.title ?: ""
        if (draft.quantity != null) quantityText = draft.quantity.toString() else if (!amountTouched) quantityText = "1"
        if (!categoryTouched) {
            categoryId = draft.categoryId ?: draft.categoryKey?.let { key -> state.categories.firstOrNull { it.builtin && it.name == key }?.id }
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
    val attach = rememberAttachActions { uris ->
        val vm = viewModel ?: return@rememberAttachActions
        scope.launch {
            val name = uris.firstOrNull()?.let { vm.importReceipt(it) }
            if (name == null) {
                showToast(context, receiptFailed)
            } else {
                receiptPath?.takeIf { it != editing?.receiptPath }?.let(vm::discardReceipt)
                receiptPath = name
            }
        }
    }
    fun close() {
        // A receipt added in this sheet and not saved is not kept.
        receiptPath?.takeIf { it != editing?.receiptPath }?.let { viewModel?.discardReceipt(it) }
        onDismiss()
    }

    val amount = Money.parse(amountText, digits)
    ModalBottomSheet(onDismissRequest = ::close) {
        Column(
            Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(if (editing == null) R.string.expense_add else R.string.expense_edit),
                style = MaterialTheme.typography.titleMedium,
            )
            if (editing == null) {
                OutlinedTextField(
                    value = line,
                    onValueChange = { voiced = false; read(it) },
                    label = { Text(stringResource(R.string.expense_line_hint)) },
                    singleLine = true,
                    isError = !understood,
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
                items(state.categories, key = { it.id }) { category ->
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
            if (viewModel != null) {
                val file = viewModel.receiptFile(receiptPath)
                if (file != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ReceiptThumbnail(file, onClick = { viewingReceipt = true })
                        TextButton(onClick = {
                            receiptPath?.takeIf { it != editing?.receiptPath }?.let(viewModel::discardReceipt)
                            receiptPath = null
                        }) { Text(stringResource(R.string.expense_receipt_remove)) }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = attach.takePhoto) { Text(stringResource(R.string.expense_receipt_photo)) }
                        OutlinedButton(onClick = attach.pickImages) { Text(stringResource(R.string.expense_receipt_pick)) }
                    }
                }
            }
            val untitled = stringResource(R.string.expense_untitled)
            Button(
                enabled = amount != null && amount > 0,
                onClick = {
                    val quantity = quantityText.toIntOrNull()?.coerceAtLeast(1) ?: 1
                    val name = title.trim().ifEmpty { state.categories.firstOrNull { it.id == categoryId }?.let { c -> c.name } ?: untitled }
                    onSave(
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
                                    barcode != null -> ExpenseSource.BARCODE
                                    voiced -> ExpenseSource.VOICE
                                    else -> ExpenseSource.TEXT
                                },
                                barcode = barcode,
                                receiptPath = receiptPath,
                                quantity = quantity,
                                createdAt = System.currentTimeMillis(),
                            ),
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.action_save)) }
        }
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
