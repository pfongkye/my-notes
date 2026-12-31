package dev.pfongkye.ideas.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.Money
import dev.pfongkye.ideas.sync.DuplicatePair
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** What the duplicates screen can ask for. */
class DuplicatesActions(
    val onBack: () -> Unit = {},
    val onKeepBoth: (String) -> Unit = {},
    val onMerge: (String) -> Unit = {},
)

/** Household sync > Possible duplicates. Wires [DuplicatesScreen] to the view model. */
@Composable
fun DuplicatesRoute(onBack: () -> Unit) {
    val viewModel: DuplicatesViewModel = viewModel()
    val pairs by viewModel.pairs.collectAsStateWithLifecycle()
    DuplicatesScreen(pairs, DuplicatesActions(onBack, viewModel::keepBoth, viewModel::merge))
}

/**
 * The received expenses that look like local ones, each next to the one it resembles. Stateless: [pairs] is the whole
 * state, so a screenshot test can render the list and the empty state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(pairs: List<DuplicatePair>, actions: DuplicatesActions) {
    BackHandler(onBack = actions.onBack)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.household_duplicates_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        if (pairs.isEmpty()) {
            Text(
                stringResource(R.string.household_duplicates_empty),
                modifier = Modifier.padding(padding).padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(
                modifier = Modifier.padding(padding).fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "intro") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.household_duplicates_intro), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.household_duplicates_merge_hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
                items(pairs, key = { it.syncId }) { pair -> PairCard(pair, actions) }
            }
        }
    }
}

@Composable
private fun PairCard(pair: DuplicatePair, actions: DuplicatesActions) {
    val locale = appLocale()
    val local = pair.local
    val incoming = pair.incoming
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Side(
                    heading = stringResource(R.string.household_duplicates_local),
                    title = local?.title,
                    amount = local?.let { Money.format(it.amountMinor, it.currency, locale) },
                    day = local?.dateDay,
                    lines = pair.localLineCount,
                    note = local?.note,
                    modifier = Modifier.weight(1f),
                )
                Side(
                    heading = stringResource(R.string.household_duplicates_incoming),
                    title = incoming.title,
                    amount = Money.format(incoming.amountMinor, incoming.currency, locale),
                    day = incoming.dateDay,
                    lines = pair.incomingLineCount,
                    note = incoming.note,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { actions.onKeepBoth(pair.syncId) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.household_duplicates_keep_both))
                }
                if (local != null) {
                    Button(onClick = { actions.onMerge(pair.syncId) }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.household_duplicates_merge))
                    }
                }
            }
        }
    }
}

@Composable
private fun Side(heading: String, title: String?, amount: String?, day: Long?, lines: Int, note: String?, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(heading, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        if (title == null || amount == null || day == null) {
            Text(stringResource(R.string.household_duplicates_gone), style = MaterialTheme.typography.bodyMedium)
            return
        }
        Text(title, style = MaterialTheme.typography.titleSmall)
        Text(amount, style = MaterialTheme.typography.bodyMedium)
        Text(
            LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale())),
            style = MaterialTheme.typography.bodySmall,
        )
        if (lines > 0) Text(pluralStringResource(R.plurals.household_duplicates_lines, lines, lines), style = MaterialTheme.typography.bodySmall)
        if (!note.isNullOrBlank()) Text(note, style = MaterialTheme.typography.bodySmall)
    }
}
