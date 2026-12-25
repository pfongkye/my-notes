package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardKind

internal fun kindLabel(kind: CardKind): Int = when (kind) {
    CardKind.IDEA -> R.string.kind_idea
    CardKind.TODO -> R.string.kind_todo
    CardKind.NOTE -> R.string.kind_note
}

/** Single choice between Idea, To-do and Note, used in the composer before saving. */
@Composable
fun KindSelector(selected: CardKind, onSelect: (CardKind) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val kinds = CardKind.entries
    SingleChoiceSegmentedButtonRow(modifier = modifier.fillMaxWidth()) {
        kinds.forEachIndexed { index, kind ->
            SegmentedButton(
                selected = kind == selected,
                onClick = { onSelect(kind) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, kinds.size),
            ) { Text(stringResource(kindLabel(kind))) }
        }
    }
}

/** Chips to change the kind of an existing card. */
@Composable
fun KindChips(selected: CardKind, onSelect: (CardKind) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CardKind.entries.forEach { kind ->
            FilterChip(selected = kind == selected, onClick = { onSelect(kind) }, label = { Text(stringResource(kindLabel(kind))) })
        }
    }
}
