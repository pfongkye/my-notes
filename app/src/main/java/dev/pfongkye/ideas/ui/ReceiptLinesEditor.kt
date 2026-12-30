package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.ReceiptCheck
import dev.pfongkye.ideas.expenses.ReceiptFinding
import dev.pfongkye.ideas.expenses.ProductNormaliser
import dev.pfongkye.ideas.expenses.ProductSuggestion
import dev.pfongkye.ideas.expenses.ReceiptLineForm
import kotlin.math.abs

/**
 * The products of a receipt as an editable list, with the result of [ReceiptCheck] against the amount paid. A line with a
 * printed reduction shows its percent. The check runs on every change, so a wrong quantity or price shows its difference.
 */
@Composable
internal fun ReceiptLinesEditor(
    forms: List<ReceiptLineForm>,
    onChange: (Int, ReceiptLineForm) -> Unit,
    onRemove: (Int) -> Unit,
    onAdd: () -> Unit,
    amountMinor: Long?,
    currency: String,
    digits: Int,
    suggestions: Map<String, ProductSuggestion> = emptyMap(),
    onAcceptSuggestion: (ProductSuggestion) -> Unit = {},
    onRejectSuggestion: (ProductSuggestion) -> Unit = {},
    accepted: Map<String, ProductSuggestion> = emptyMap(),
    onUndoSuggestion: (ProductSuggestion) -> Unit = {},
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.expense_lines_title), style = MaterialTheme.typography.titleSmall)
        forms.forEachIndexed { index, form ->
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = form.name,
                        onValueChange = { onChange(index, form.copy(name = it)) },
                        label = { Text(stringResource(R.string.expense_line_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    suggestions[ProductNormaliser.key(form.name)]?.let { suggestion ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.expense_line_same_as, suggestion.productName),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onAcceptSuggestion(suggestion) }) { Text(stringResource(R.string.expense_line_same_yes)) }
                            TextButton(onClick = { onRejectSuggestion(suggestion) }) { Text(stringResource(R.string.expense_line_same_no)) }
                        }
                    }
                    accepted[ProductNormaliser.key(form.name)]?.let { done ->
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.expense_line_linked_to, done.productName),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { onUndoSuggestion(done) }) { Text(stringResource(R.string.action_undo)) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = form.quantity,
                            onValueChange = { onChange(index, form.copy(quantity = it)) },
                            label = { Text(stringResource(R.string.expense_quantity)) },
                            suffix = form.unit?.let { unit -> { Text(unit) } },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = form.unitPrice,
                            onValueChange = { onChange(index, form.copy(unitPrice = it)) },
                            label = { Text(stringResource(R.string.expense_line_unit_price)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            value = form.total,
                            onValueChange = { onChange(index, form.copy(total = it)) },
                            label = { Text(stringResource(R.string.expense_line_total)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = form.discount,
                            onValueChange = { onChange(index, form.copy(discount = it)) },
                            label = {
                                Text(
                                    form.percent?.let { stringResource(R.string.expense_line_discount_percent, it) }
                                        ?: stringResource(R.string.expense_line_discount),
                                )
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onRemove(index) }) { Text(stringResource(R.string.expense_line_remove)) }
                    }
                }
            }
        }
        OutlinedButton(onClick = onAdd) { Text(stringResource(R.string.expense_line_add)) }
        val lines = ReceiptLineForm.linesOf(forms, digits)
        if (lines.isNotEmpty() && amountMinor != null) {
            val result = ReceiptCheck.check(lines, amountMinor)
            val sum = result.findings.firstOrNull { it is ReceiptFinding.SumMismatch }
            val text = when {
                sum != null -> {
                    val shown = Money.format(abs(result.differenceMinor), currency, appLocale())
                    if (result.differenceMinor > 0) stringResource(R.string.expense_lines_over, shown) else stringResource(R.string.expense_lines_under, shown)
                }
                result.findings.isNotEmpty() -> stringResource(R.string.expense_lines_check_other)
                else -> stringResource(R.string.expense_lines_check_ok)
            }
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (result.ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
        }
    }
}
