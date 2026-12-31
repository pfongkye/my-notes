package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.expenses.search.ExpenseSearchHit
import dev.pfongkye.ideas.expenses.search.MatchReason
import dev.pfongkye.ideas.expenses.search.SearchMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The search inside the Expenses module: a query field, date and category chips, a note about how meaning is used, and the hits
 * grouped as expenses, products and bank drafts. Each row says why it matched. [onOpen] gets the tapped hit and the
 * module decides where it leads (an expense, a product's latest expense, the bank sync screen).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExpenseSearchScreen(
    state: ExpenseSearchUiState,
    onQuery: (String) -> Unit = {},
    onDate: (ExpenseDatePreset) -> Unit = {},
    /** The categories to offer as chips, the removed ones left out by the caller. */
    categories: List<ExpenseCategoryEntity> = emptyList(),
    onToggleCategory: (Long) -> Unit = {},
    onClearCategories: () -> Unit = {},
    onOpen: (ExpenseSearchHit) -> Unit = {},
    onAllowCloud: () -> Unit = {},
    onKeepKeyword: () -> Unit = {},
    onReindex: () -> Unit = {},
    onRevokeCloud: () -> Unit = {},
    onBack: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (state.query.isEmpty()) runCatching { focus.requestFocus() } }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.expense_search_open)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "field") {
                OutlinedTextField(
                    value = state.query,
                    onValueChange = onQuery,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.expense_search_hint), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                    trailingIcon = {
                        if (state.query.isNotEmpty()) {
                            IconButton(onClick = { onQuery("") }) {
                                Icon(SearchIcons.Close, contentDescription = stringResource(R.string.expense_search_clear))
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(),
                )
            }
            item(key = "chips") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateChip(ExpenseDatePreset.ANY, R.string.expense_search_filter_any, state, onDate)
                    DateChip(ExpenseDatePreset.DAYS_30, R.string.expense_search_filter_30, state, onDate)
                    DateChip(ExpenseDatePreset.THIS_YEAR, R.string.expense_search_filter_year, state, onDate)
                }
            }
            if (categories.isNotEmpty()) {
                item(key = "categories") { CategoryChips(categories, state.filter.categoryIds, onToggleCategory, onClearCategories) }
            }
            if (state.hasQuery) {
                item(key = "note") { ModeNote(state, onAllowCloud, onKeepKeyword, onReindex, onRevokeCloud) }
            }
            if (!state.hasQuery) {
                item(key = "empty") { Text(stringResource(R.string.expense_search_empty), style = MaterialTheme.typography.bodyMedium) }
            } else if (state.loaded && state.groups.isEmpty()) {
                item(key = "none") { Text(stringResource(R.string.expense_search_no_results), style = MaterialTheme.typography.bodyMedium) }
            }
            for (group in state.groups) {
                item(key = "header-${group.kind}") {
                    Text(
                        stringResource(groupTitle(group.kind)),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                items(group.hits, key = { "${it.kind}-${it.id}" }) { hit -> HitRow(hit, onOpen) }
            }
        }
    }
}

private fun groupTitle(kind: EmbeddingKind): Int = when (kind) {
    EmbeddingKind.EXPENSE -> R.string.expense_search_group_expenses
    EmbeddingKind.PRODUCT -> R.string.expense_search_group_products
    EmbeddingKind.BANK -> R.string.expense_search_group_bank
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateChip(preset: ExpenseDatePreset, label: Int, state: ExpenseSearchUiState, onDate: (ExpenseDatePreset) -> Unit) {
    FilterChip(selected = state.filter.date == preset, onClick = { onDate(preset) }, label = { Text(stringResource(label)) })
}

/** "All categories" and one chip per category, in a row that scrolls sideways. A chip toggles its category. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryChips(categories: List<ExpenseCategoryEntity>, selected: Set<Long>, onToggle: (Long) -> Unit, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = selected.isEmpty(), onClick = onClear, label = { Text(stringResource(R.string.expense_search_filter_all_categories)) })
        for (category in categories) {
            FilterChip(
                selected = category.id in selected,
                onClick = { onToggle(category.id) },
                label = { Text(categoryName(category)) },
                leadingIcon = { Box(Modifier.size(12.dp).background(Color(category.color), CircleShape)) },
            )
        }
    }
}

/** One note under the chips for the mode the search is in: why meaning is not used, or how it is. */
@Composable
private fun ModeNote(state: ExpenseSearchUiState, onAllowCloud: () -> Unit, onKeepKeyword: () -> Unit, onReindex: () -> Unit, onRevokeCloud: () -> Unit) {
    val style = MaterialTheme.typography.bodySmall
    when (state.mode) {
        SearchMode.KEYWORD_ONLY_OFF -> Text(stringResource(R.string.expense_search_mode_off), style = style)
        SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT -> {
            val cloud = state.cloud
            if (cloud != null && !state.consentDismissed) {
                ConsentCard(cloud, onAllowCloud, onKeepKeyword)
            } else {
                Text(stringResource(R.string.expense_search_consent_declined), style = style)
            }
        }
        SearchMode.KEYWORD_ONLY_BUILDING -> Column {
            Text(stringResource(R.string.expense_search_mode_building, state.indexed, state.total), style = style)
            if (state.cloud != null) TextButton(onClick = onRevokeCloud) { Text(stringResource(R.string.expense_search_consent_withdraw)) }
        }
        SearchMode.KEYWORD_ONLY_ERROR -> Text(stringResource(R.string.expense_search_mode_error), style = style)
        SearchMode.KEYWORD_ONLY_SHORT -> Text(stringResource(R.string.expense_search_mode_short), style = style)
        SearchMode.HYBRID -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.working) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(
                    if (state.working) {
                        stringResource(R.string.expense_search_mode_working)
                    } else {
                        state.cloud?.let { stringResource(R.string.expense_search_mode_cloud, it.provider) }
                            ?: stringResource(R.string.expense_search_mode_device)
                    },
                    style = style,
                )
            }
            TextButton(onClick = onReindex) { Text(stringResource(R.string.expense_search_reindex)) }
            if (state.cloud != null) TextButton(onClick = onRevokeCloud) { Text(stringResource(R.string.expense_search_consent_withdraw)) }
        }
        null -> Unit
    }
}

/** Says what would leave the phone, and to whom, before anything is sent. Nothing is embedded until Allow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConsentCard(cloud: CloudTarget, onAllow: () -> Unit, onKeepKeyword: () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.expense_search_consent_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.expense_search_consent_body, cloud.provider, cloud.model), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAllow) { Text(stringResource(R.string.expense_search_consent_allow)) }
                OutlinedButton(onClick = onKeepKeyword) { Text(stringResource(R.string.expense_search_consent_keep_keyword)) }
            }
        }
    }
}

@Composable
private fun HitRow(hit: ExpenseSearchHit, onOpen: (ExpenseSearchHit) -> Unit) {
    val locale = appLocale()
    val date = LocalDate.ofEpochDay(hit.dateDay).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    val why = stringResource(
        when (hit.why) {
            MatchReason.KEYWORD -> R.string.expense_search_why_keyword
            MatchReason.MEANING -> R.string.expense_search_why_meaning
            MatchReason.BOTH -> R.string.expense_search_why_both
        },
    )
    Card(Modifier.fillMaxWidth().clickable { onOpen(hit) }) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(hit.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(Money.format(hit.amountMinor, hit.currency, locale), style = MaterialTheme.typography.bodyLarge)
            }
            Text("$date · $why", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
