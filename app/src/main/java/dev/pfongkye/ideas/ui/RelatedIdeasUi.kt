package dev.pfongkye.ideas.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.LinkAction
import dev.pfongkye.ideas.data.MergePlan
import dev.pfongkye.ideas.data.RelatedCard
import dev.pfongkye.ideas.data.RelatedState

/** "N idées liées" on the card detail. Nothing is shown for a card with no related idea. */
@Composable
internal fun RelatedBadge(count: Int) {
    if (count <= 0) return
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.small) {
        Text(
            pluralStringResource(R.plurals.related_badge, count, count),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

/**
 * "Idées liées": the cards the user linked, then the suggestions with Lier, Fusionner and Ignorer. Buttons wrap, so
 * the section holds at font scale 1.3 on a 360 dp width and in landscape.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RelatedSection(
    related: RelatedState,
    onOpen: (String) -> Unit,
    onLink: (String, LinkAction) -> Unit,
    onMerge: (String) -> Unit,
) {
    if (related.count == 0) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.related_title), style = MaterialTheme.typography.titleSmall)
        related.linked.forEach { card ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CardLine(card, Modifier.clickable { onOpen(card.cardId) })
                    Text(stringResource(R.string.related_linked), style = MaterialTheme.typography.labelSmall)
                    TextButton(onClick = { onLink(card.cardId, LinkAction.DISMISS) }) { Text(stringResource(R.string.related_unlink)) }
                }
            }
        }
        related.suggestions.forEach { card ->
            OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    CardLine(card, Modifier.clickable { onOpen(card.cardId) })
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onLink(card.cardId, LinkAction.ACCEPT) }) { Text(stringResource(R.string.related_link)) }
                        TextButton(onClick = { onMerge(card.cardId) }) { Text(stringResource(R.string.related_merge)) }
                        TextButton(onClick = { onLink(card.cardId, LinkAction.DISMISS) }) { Text(stringResource(R.string.related_ignore)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardLine(card: RelatedCard, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            card.title.ifBlank { stringResource(R.string.library_card_untitled) },
            style = MaterialTheme.typography.titleSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (card.summary.isNotBlank()) {
            Text(card.summary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The captures a card was made from, each with "Séparer". Shown only for a card made from several. */
@Composable
internal fun SourcesSection(captures: List<SourceCapture>, onSplit: (String) -> Unit) {
    if (captures.size < 2) return
    val context = LocalContext.current
    var target by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.split_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.split_note), style = MaterialTheme.typography.bodySmall)
        captures.forEach { capture ->
            Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                Text(
                    formatDate(context, capture.createdAt) + " · " + stringResource(captureTypeLabel(capture.type)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { target = capture.captureId }) { Text(stringResource(R.string.split_action)) }
            }
        }
    }
    target?.let { id ->
        AlertDialog(
            onDismissRequest = { target = null },
            title = { Text(stringResource(R.string.split_confirm_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.split_confirm_message))
                    Text(stringResource(R.string.split_limit), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    target = null
                    onSplit(id)
                }) { Text(stringResource(R.string.split_action)) }
            },
            dismissButton = { TextButton(onClick = { target = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** What merging does, in the words of [MergePlan], so the confirmation shows exactly what will be written. */
@Composable
internal fun MergeDialog(plan: MergePlan, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val untitled = stringResource(R.string.library_card_untitled)
    val absorbed = plan.absorbedTitle.ifBlank { untitled }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.merge_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.merge_line_remove, absorbed))
                Text(pluralStringResource(R.plurals.merge_line_captures, plan.movedCaptureIds.size, plan.movedCaptureIds.size))
                Text(
                    if (plan.titleFromAbsorbed) stringResource(R.string.merge_line_title_other, plan.title)
                    else stringResource(R.string.merge_line_title_kept, plan.title.ifBlank { untitled }),
                )
                if (plan.summaryFromAbsorbed) Text(stringResource(R.string.merge_line_summary_other))
                Text(stringResource(R.string.merge_line_body, absorbed, plan.keptDate, plan.absorbedDate))
                if (plan.absorbedSummaryInBody) Text(stringResource(R.string.merge_line_summary_body))
                Text(
                    if (plan.addedTags.isEmpty()) stringResource(R.string.merge_line_tags_none)
                    else stringResource(R.string.merge_line_tags, plan.addedTags.joinToString(" ") { "#$it" }),
                )
                Text(pluralStringResource(R.plurals.merge_line_questions, plan.addedQuestions, plan.addedQuestions))
                Text(stringResource(R.string.merge_line_undo), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.related_merge)) } },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}
