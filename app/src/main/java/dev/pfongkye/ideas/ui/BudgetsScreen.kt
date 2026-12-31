package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.expenses.Money
import java.util.Currency

/** Sets the monthly limits (overall and per category), the warning percent, and the currency. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetsScreen(
    state: ExpensesState,
    onSetBudget: (categoryId: Long?, limitMinor: Long?, warnPercent: Int) -> Unit,
    onSetCurrency: (String) -> Unit,
    onBack: () -> Unit,
    /** The "Receipt folder" section, passed in so this screen needs no knowledge of folders. Null in previews. */
    receiptFolder: (@Composable () -> Unit)? = null,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.expense_budgets)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.expense_budgets_intro), style = MaterialTheme.typography.bodyMedium)
            CurrencyField(state.currency, state.currencyLocked, onSetCurrency)
            receiptFolder?.invoke()
            BudgetCard(
                key = "overall",
                title = stringResource(R.string.expense_budget_overall),
                state = state,
                categoryId = null,
                status = state.overall,
                onSet = onSetBudget,
            )
            state.activeCategories.forEach { category ->
                BudgetCard(
                    key = "cat-${category.id}",
                    title = categoryName(category),
                    state = state,
                    categoryId = category.id,
                    status = state.categoryStatus[category.id],
                    onSet = onSetBudget,
                )
            }
        }
    }
}

@Composable
private fun CurrencyField(current: String, locked: Boolean, onSet: (String) -> Unit) {
    var text by rememberSaveable(current) { mutableStateOf(current) }
    val valid = runCatching { Currency.getInstance(text.uppercase()) }.isSuccess
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it.take(3).uppercase()
            if (runCatching { Currency.getInstance(text) }.isSuccess) onSet(text)
        },
        label = { Text(stringResource(R.string.expense_currency)) },
        isError = !valid,
        enabled = !locked,
        supportingText = if (locked) ({ Text(stringResource(R.string.expense_currency_locked)) }) else null,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun BudgetCard(
    key: String,
    title: String,
    state: ExpensesState,
    categoryId: Long?,
    status: BudgetStatus?,
    onSet: (Long?, Long?, Int) -> Unit,
) {
    val stored = state.budgets.firstOrNull { it.categoryId == categoryId && it.month == null }
    var limitText by rememberSaveable(key) { mutableStateOf(stored?.let { Money.plain(it.limitMinor, Money.digitsOf(state.currency)) } ?: "") }
    var warnText by rememberSaveable(key) { mutableStateOf((stored?.warnPercent ?: 80).toString()) }
    fun apply(limit: String, warn: String) {
        val warnPercent = warn.toIntOrNull()?.coerceIn(1, 100) ?: 80
        onSet(categoryId, if (limit.isBlank()) null else Money.parse(limit, Money.digitsOf(state.currency)), warnPercent)
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = limitText,
                    onValueChange = { limitText = it; apply(it, warnText) },
                    label = { Text(stringResource(R.string.expense_limit, state.currency)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(2f),
                )
                OutlinedTextField(
                    value = warnText,
                    onValueChange = { warnText = it.filter(Char::isDigit).take(3); apply(limitText, warnText) },
                    label = { Text(stringResource(R.string.expense_warn_percent)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                )
            }
            if (status != null) BudgetBar(status, state.currency)
        }
    }
}
