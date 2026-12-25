package dev.pfongkye.ideas.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.ChartData
import dev.pfongkye.ideas.expenses.CategoryForecast
import dev.pfongkye.ideas.expenses.InventoryState
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.PriceChange
import dev.pfongkye.ideas.expenses.ProductForecast
import dev.pfongkye.ideas.expenses.ProductLine
import dev.pfongkye.ideas.expenses.formatQuantity
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** "×3" for pieces, "1.25 kg" for a weight. */
internal fun quantityText(milli: Long, unit: String, locale: Locale): String =
    if (unit.isEmpty()) "×" + formatQuantity(milli, locale) else formatQuantity(milli, locale) + " " + unit

private fun monthText(month: YearMonth, locale: Locale): String =
    month.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)).replaceFirstChar { it.uppercase() }

@Composable
private fun changeText(change: PriceChange): String = when {
    change.percent > 0 -> stringResource(R.string.inventory_price_up, change.percent)
    change.percent < 0 -> stringResource(R.string.inventory_price_down, -change.percent)
    else -> stringResource(R.string.inventory_price_same)
}

/**
 * The products bought in the selected month with what they cost, statistics, a forecast for the next month and, on tap,
 * the detail of a product. Only the lines read from receipts are counted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(
    state: InventoryState,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onRename: (Long, String) -> Unit,
    onMerge: (Long, Long) -> Unit,
    onSetCategory: (Long, Long?) -> Unit,
    onSetBarcode: (Long, String?) -> Unit,
    onBack: () -> Unit,
) {
    val locale = appLocale()
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedUnit by rememberSaveable { mutableStateOf("") }
    val select: (Long, String) -> Unit = { id, unit -> selectedId = id; selectedUnit = unit }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.inventory_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onPreviousMonth) { Text("‹ " + stringResource(R.string.expense_previous)) }
                    Text(monthText(state.month.yearMonth, locale), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onNextMonth) { Text(stringResource(R.string.expense_next) + " ›") }
                }
            }
            item { Text(stringResource(R.string.inventory_intro), style = MaterialTheme.typography.bodySmall) }
            if (state.isEmpty) {
                item { Text(stringResource(R.string.inventory_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp)) }
            } else {
                item { InventorySummary(state) }
                items(state.lines, key = { "line-${it.productId}-${it.unit}" }) { line ->
                    ProductCard(line, state) { select(line.productId, line.unit) }
                }
                item { InventoryStatistics(state) }
            }
            item { InventoryForecastSection(state, select) }
        }
    }
    val id = selectedId
    val product = id?.let { pid -> state.products.firstOrNull { it.id == pid } }
    if (id != null && product == null) selectedId = null
    if (id != null && product != null) {
        ProductSheet(
            state = state,
            productId = id,
            unit = selectedUnit,
            onRename = { onRename(id, it) },
            onMerge = { onMerge(id, it); selectedId = null },
            onSetCategory = { onSetCategory(id, it) },
            onSetBarcode = { onSetBarcode(id, it) },
            onDismiss = { selectedId = null },
        )
    }
}

@Composable
private fun InventorySummary(state: InventoryState) {
    val locale = appLocale()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.inventory_spent_on_products), style = MaterialTheme.typography.labelMedium)
            Text(Money.format(state.spentMinor, state.currency, locale), style = MaterialTheme.typography.headlineMedium)
            if (state.discountMinor > 0) {
                Text(stringResource(R.string.inventory_discounts_saved, Money.format(state.discountMinor, state.currency, locale)), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ProductCard(line: ProductLine, state: InventoryState, onClick: () -> Unit) {
    val locale = appLocale()
    val money = { minor: Long -> Money.format(minor, state.currency, locale) }
    val category = categoryName(state.categories.firstOrNull { it.id == line.categoryId })
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(line.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(money(line.spentMinor), style = MaterialTheme.typography.titleSmall)
            }
            Text(
                quantityText(line.quantityMilli, line.unit, locale) + " · " + stringResource(R.string.inventory_purchases, line.purchases) + " · " + category,
                style = MaterialTheme.typography.bodySmall,
            )
            val prices = listOfNotNull(
                line.averagePriceMinor?.let { stringResource(R.string.inventory_avg_price, money(it)) },
                line.lastPriceMinor?.let { stringResource(R.string.inventory_last_price, money(it)) },
            )
            if (prices.isNotEmpty()) Text(prices.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                line.change?.let {
                    val color = if (it.percent > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    Text(changeText(it), style = MaterialTheme.typography.bodySmall, color = color)
                }
                if (line.discountMinor > 0) {
                    Text(stringResource(R.string.inventory_discounts_saved, money(line.discountMinor)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun InventoryStatistics(state: InventoryState) {
    val locale = appLocale()
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.inventory_statistics), style = MaterialTheme.typography.titleMedium)
            if (state.topSpend.isNotEmpty()) {
                ChartSection(R.string.inventory_top_spend) {
                    val summary = state.topSpend.joinToString(", ") { it.label + " " + Money.format(it.value, state.currency, locale) }
                    ProductBars(state.topSpend, { Money.format(it, state.currency, locale) }, stringResource(R.string.inventory_cd_top_spend, summary))
                }
            }
            state.topQuantity.forEach { (unit, bars) ->
                val title = if (unit.isEmpty()) stringResource(R.string.inventory_top_quantity_pieces) else stringResource(R.string.inventory_top_quantity_unit, unit)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    val summary = bars.joinToString(", ") { it.label + " " + quantityText(it.value, unit, locale) }
                    ProductBars(bars, { quantityText(it, unit, locale) }, stringResource(R.string.inventory_cd_top_quantity, title, summary))
                }
            }
        }
    }
}

@Composable
private fun InventoryForecastSection(state: InventoryState, onOpen: (Long, String) -> Unit) {
    val locale = appLocale()
    val forecast = state.forecast
    val money = { minor: Long -> Money.format(minor, state.currency, locale) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.inventory_forecast_title, monthText(forecast.month.yearMonth, locale)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.inventory_forecast_method), style = MaterialTheme.typography.bodySmall)
            if (forecast.products.isEmpty()) {
                Text(stringResource(R.string.inventory_forecast_empty), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(stringResource(R.string.inventory_forecast_total, money(forecast.products.sumOf { it.expectedSpendMinor })), style = MaterialTheme.typography.titleSmall)
            forecast.overall?.let { overall ->
                Text(stringResource(R.string.inventory_forecast_overall_note), style = MaterialTheme.typography.bodySmall)
                BudgetBar(overall, state.currency)
            }
            if (forecast.categories.isNotEmpty()) {
                Text(stringResource(R.string.inventory_forecast_categories), style = MaterialTheme.typography.titleSmall)
                forecast.categories.forEach { CategoryForecastRow(it, state) }
            }
            val likely = forecast.likelyToBuy
            if (likely.isNotEmpty()) {
                Text(stringResource(R.string.inventory_likely_title), style = MaterialTheme.typography.titleSmall)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    likely.forEach { p ->
                        AssistChip(onClick = { onOpen(p.productId, p.unit) }, label = { Text(state.nameOf(p.productId)) })
                    }
                }
            }
            Text(stringResource(R.string.inventory_forecast_products), style = MaterialTheme.typography.titleSmall)
            forecast.products.forEach { p -> ForecastRow(p, state) { onOpen(p.productId, p.unit) } }
        }
    }
}

@Composable
private fun CategoryForecastRow(row: CategoryForecast, state: InventoryState) {
    val locale = appLocale()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(categoryName(state.categories.firstOrNull { it.id == row.categoryId }), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(Money.format(row.expectedSpendMinor, state.currency, locale), style = MaterialTheme.typography.bodyMedium)
        }
        if (row.lowHistory) Text(stringResource(R.string.inventory_low_history), style = MaterialTheme.typography.labelSmall, color = WarningColor)
        row.budget?.let { BudgetBar(it, state.currency) }
    }
}

@Composable
private fun ForecastRow(p: ProductForecast, state: InventoryState, onClick: () -> Unit) {
    val locale = appLocale()
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(state.nameOf(p.productId), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(Money.format(p.expectedSpendMinor, state.currency, locale), style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            stringResource(R.string.inventory_expected_quantity, quantityText(p.expectedQuantityMilli, p.unit, locale)) +
                (if (p.lowHistory) " · " + stringResource(R.string.inventory_low_history) else ""),
            style = MaterialTheme.typography.bodySmall,
            color = if (p.lowHistory) WarningColor else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A dialog with one text field. [onSave] gets the text as typed. */
@Composable
private fun TextDialog(title: String, label: String, initial: String, onSave: (String) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(text) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private enum class ProductDialog { RENAME, BARCODE, CATEGORY, MERGE }

/** The detail of one product in one unit: figures, charts and the actions rename, category, barcode and merge. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProductSheet(
    state: InventoryState,
    productId: Long,
    unit: String,
    onRename: (String) -> Unit,
    onMerge: (Long) -> Unit,
    onSetCategory: (Long?) -> Unit,
    onSetBarcode: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val locale = appLocale()
    val product = state.products.first { it.id == productId }
    val line = state.lines.firstOrNull { it.productId == productId && it.unit == unit }
    var dialog by remember { mutableStateOf<ProductDialog?>(null) }
    val money = { minor: Long -> Money.format(minor, state.currency, locale) }
    val category = state.categories.firstOrNull { it.id == (product.categoryId ?: line?.categoryId) }
    val trend = ChartData.productTrend(state.rows, productId, unit, state.month)
    val prices = ChartData.priceHistory(state.rows, productId, unit, state.month)
    val labels = trend.map { it.month.month.getDisplayName(TextStyle.SHORT, locale) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(product.displayName, style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.inventory_category_line, categoryName(category)) +
                    (if (product.categoryId == null) " " + stringResource(R.string.inventory_category_follows) else ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            product.barcode?.let { Text(stringResource(R.string.inventory_barcode_line, it), style = MaterialTheme.typography.bodyMedium) }
            if (line == null) {
                Text(stringResource(R.string.inventory_not_bought_this_month), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    quantityText(line.quantityMilli, unit, locale) + " · " + stringResource(R.string.inventory_purchases, line.purchases) + " · " + money(line.spentMinor),
                    style = MaterialTheme.typography.bodyMedium,
                )
                line.change?.let { Text(changeText(it), style = MaterialTheme.typography.bodyMedium) }
            }
            ChartSection(R.string.inventory_chart_quantity) {
                val summary = trend.indices.joinToString(", ") { "${labels[it]} ${quantityText(trend[it].quantityMilli, unit, locale)}" }
                ValueColumns(labels, trend.map { it.quantityMilli }, stringResource(R.string.inventory_cd_quantity, summary))
            }
            ChartSection(R.string.inventory_chart_spend) {
                val summary = trend.indices.joinToString(", ") { "${labels[it]} ${money(trend[it].spentMinor)}" }
                ValueColumns(labels, trend.map { it.spentMinor }, stringResource(R.string.inventory_cd_spend, summary))
            }
            ChartSection(R.string.inventory_chart_price) {
                if (prices.isEmpty()) Text(stringResource(R.string.inventory_price_empty), style = MaterialTheme.typography.bodySmall)
                else PriceLine(prices, state.currency)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { dialog = ProductDialog.RENAME }) { Text(stringResource(R.string.inventory_rename)) }
                OutlinedButton(onClick = { dialog = ProductDialog.CATEGORY }) { Text(stringResource(R.string.inventory_set_category)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { dialog = ProductDialog.BARCODE }) { Text(stringResource(R.string.inventory_set_barcode)) }
                OutlinedButton(onClick = { dialog = ProductDialog.MERGE }, enabled = state.products.size > 1) { Text(stringResource(R.string.inventory_merge)) }
            }
            Text(stringResource(R.string.inventory_merge_hint), style = MaterialTheme.typography.bodySmall)
            Column(Modifier.padding(bottom = 24.dp)) {}
        }
    }
    when (dialog) {
        ProductDialog.RENAME -> TextDialog(
            stringResource(R.string.inventory_rename), stringResource(R.string.inventory_name_label), product.displayName,
            onSave = { onRename(it); dialog = null }, onCancel = { dialog = null },
        )
        ProductDialog.BARCODE -> TextDialog(
            stringResource(R.string.inventory_set_barcode), stringResource(R.string.inventory_barcode_label), product.barcode.orEmpty(),
            onSave = { onSetBarcode(it); dialog = null }, onCancel = { dialog = null },
        )
        ProductDialog.CATEGORY -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.inventory_set_category)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    TextButton(onClick = { onSetCategory(null); dialog = null }) { Text(stringResource(R.string.inventory_category_follow_expense)) }
                    state.categories.filter { !it.archived || it.id == product.categoryId }.forEach { c ->
                        TextButton(onClick = { onSetCategory(c.id); dialog = null }) { Text(categoryName(c)) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        ProductDialog.MERGE -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.inventory_merge_into, product.displayName)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    state.products.filter { it.id != productId }.forEach { other ->
                        TextButton(onClick = { onMerge(other.id); dialog = null }) { Text(other.displayName) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        null -> {}
    }
}
