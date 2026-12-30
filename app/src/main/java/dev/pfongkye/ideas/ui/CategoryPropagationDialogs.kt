package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.CategoryPropagation
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.SimilarExpenses
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** One similar expense in the offer: what the user needs to recognise it. */
data class SimilarRow(val title: String, val date: String, val amount: String)

/** A category the user can give to all the similar expenses, with how many of them have it now. */
data class CategoryChoice(val id: Long, val name: String, val count: Int)

/** Most rows the offer lists; the rest is counted, so a merchant with a long history does not fill the screen. */
private const val MAX_ROWS = 6

/** "Apply [categoryName] to N similar expenses?" with the list. Nothing changes until [onApply]. */
@Composable
fun CategoryOfferDialog(categoryName: String, rows: List<SimilarRow>, onApply: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.category_offer_title, rows.size, rows.size, categoryName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.category_offer_message))
                rows.take(MAX_ROWS).forEach { row ->
                    Column {
                        Text(row.title, style = MaterialTheme.typography.bodyMedium)
                        Text("${row.date} · ${row.amount}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (rows.size > MAX_ROWS) {
                    Text(stringResource(R.string.category_offer_more, rows.size - MAX_ROWS), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = onApply) { Text(stringResource(R.string.category_offer_apply)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.category_offer_decline)) } },
    )
}

/**
 * The similar expenses of [merchant] already have other categories, so nothing is overwritten silently: one tap on a
 * category in [choices] gives it to all of them, [onKeep] leaves everything as it is.
 */
@Composable
fun CategoryConflictDialog(merchant: String, choices: List<CategoryChoice>, uncategorisedCount: Int, onPick: (Long) -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit = {}) {
    AlertDialog(
        // Back or a tap outside decides nothing, so it is not remembered as "keep".
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.category_conflict_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.category_conflict_message, merchant))
                choices.forEach { choice ->
                    OutlinedButton(onClick = { onPick(choice.id) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.category_conflict_choice, choice.name, choice.count))
                    }
                }
                if (uncategorisedCount > 0) {
                    Text(
                        pluralStringResource(R.plurals.category_conflict_uncategorised, uncategorisedCount, uncategorisedCount),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.category_conflict_keep)) } },
    )
}

/** Shows the dialog that fits [propagation]: the offer for uncategorised expenses, or the conflict prompt. */
@Composable
fun CategoryPropagationHost(
    propagation: CategoryPropagation,
    state: ExpensesState,
    onApply: (expenseIds: List<Long>, categoryId: Long) -> Unit,
    onKeep: () -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = appLocale()
    fun name(id: Long) = state.categories.firstOrNull { it.id == id }
    when (val analysis = propagation.analysis) {
        is SimilarExpenses.Analysis.Offer -> {
            val rows = analysis.uncategorised.map { it.toRow(locale) }
            CategoryOfferDialog(
                categoryName = categoryName(name(propagation.categoryId)),
                rows = rows,
                onApply = { onApply(analysis.uncategorised.map { it.id }, propagation.categoryId) },
                onDismiss = onDismiss,
            )
        }
        is SimilarExpenses.Analysis.Conflict -> {
            val counts = analysis.counts + (propagation.categoryId to (analysis.counts[propagation.categoryId] ?: 0))
            // The chosen category first, then the others by how many expenses have them.
            val choices = counts.entries.sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.key == propagation.categoryId }.thenByDescending { it.value })
                .map { CategoryChoice(it.key, categoryName(name(it.key)), it.value) }
            val merchant = state.expenses.firstOrNull { it.id == propagation.expenseId }?.title ?: propagation.merchantKey
            CategoryConflictDialog(
                merchant = merchant,
                choices = choices,
                uncategorisedCount = analysis.uncategorised.size,
                // The saved expense joins the similar ones, so all of them end with the same category.
                onPick = { id -> onApply(propagation.similar.map { it.id } + propagation.expenseId, id) },
                onKeep = onKeep,
                onDismiss = onDismiss,
            )
        }
        SimilarExpenses.Analysis.NoSimilar -> Unit
    }
}

private fun ExpenseEntity.toRow(locale: java.util.Locale) = SimilarRow(
    title = title,
    date = LocalDate.ofEpochDay(dateDay).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)),
    amount = Money.format(amountMinor, currency, locale),
)
