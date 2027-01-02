package dev.pfongkye.ideas.learn.tree.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.model.SkillState
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeFilter
import dev.pfongkye.ideas.learn.tree.model.TreeFilterIndex

fun SkillState.labelRes(): Int = when (this) {
    SkillState.DUE -> R.string.learn_tree_state_due
    SkillState.OVERDUE -> R.string.learn_tree_state_overdue
    SkillState.LOCKED -> R.string.learn_tree_state_locked
    SkillState.IN_PROGRESS -> R.string.learn_tree_state_in_progress
    SkillState.MASTERED -> R.string.learn_tree_state_mastered
}

/** "N of M shown" and the "Clear filters" button. Shown next to the Filters button whenever a filter is set. */
@Composable
fun FilterSummary(index: TreeFilterIndex, onClear: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.learn_tree_filter_count, index.matchCount, index.total), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onClear) { Text(stringResource(R.string.learn_tree_filter_clear)) }
    }
}

/**
 * Filter controls shared by the map, wheel and list: domains (multi select), states, mastery range and the "hide non-matching" switch.
 * Scrolls when it is taller than 320 dp so it never pushes the tree off small screens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TreeFilterPanel(
    tree: SkillTree,
    filter: TreeFilter,
    index: TreeFilterIndex,
    onFilter: (TreeFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stringResource(R.string.learn_tree_filter_domains), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (d in tree.domains) {
                FilterChip(selected = d.id in filter.domains, onClick = { onFilter(filter.toggleDomain(d.id)) }, label = { Text(d.title) })
            }
        }
        Text(stringResource(R.string.learn_tree_filter_states), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in SkillState.entries) {
                FilterChip(selected = s in filter.states, onClick = { onFilter(filter.toggleState(s)) }, label = { Text(stringResource(s.labelRes())) })
            }
        }
        Text(stringResource(R.string.learn_tree_filter_mastery, filter.masteryMin, filter.masteryMax), style = MaterialTheme.typography.labelLarge)
        RangeSlider(
            value = filter.masteryMin.toFloat()..filter.masteryMax.toFloat(),
            onValueChange = { onFilter(filter.withMastery(Math.round(it.start), Math.round(it.endInclusive))) },
            valueRange = 0f..100f,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.learn_tree_filter_hide), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            Switch(checked = filter.hideNonMatching, onCheckedChange = { onFilter(filter.withHide(it)) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.learn_tree_filter_count, index.matchCount, index.total), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { onFilter(TreeFilter()) }, enabled = filter.isActive || filter.hideNonMatching) {
                Text(stringResource(R.string.learn_tree_filter_clear))
            }
        }
    }
}
