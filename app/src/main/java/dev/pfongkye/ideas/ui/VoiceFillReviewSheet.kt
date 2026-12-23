package dev.pfongkye.ideas.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.voice.ProfileRun
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.ReviewItem
import dev.pfongkye.ideas.pdf.voice.ReviewState
import dev.pfongkye.ideas.pdf.voice.TargetKind

/**
 * What the model proposed, per page, each with the label of the field, the words the user said, and Accept, Skip or Edit.
 * Values marked "À vérifier" start skipped. Only accepted values are applied. Stateless: the state is [review], so a
 * screenshot test can show it. Nothing here is saved: the values are in memory only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceFillReviewSheet(
    review: ReviewState,
    onAction: (ReviewAction) -> Unit,
    onApply: () -> Unit,
    onApplyAll: () -> Unit,
    onCancel: () -> Unit,
    profile: ProfileRun? = null,
    onSwapParents: () -> Unit = {},
    onSpeakTheRest: () -> Unit = {},
) {
    var editing by remember { mutableStateOf<String?>(null) }
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnClickOutside = false,
            // Values copied from the saved details must not end up in a screenshot or the recent-apps picture.
            securePolicy = if (profile != null) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
        ),
    ) {
        Surface(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.vf_review_title), style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Saved details: who fills which column, and the two ways to change the run. At the top of the list, so
                    // the list keeps its room at font scale 1.3 and in landscape.
                    if (profile != null) {
                        item(key = "profile-run") {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (profile.parents.isNotEmpty()) {
                                    Text(stringResource(R.string.vf_review_parents, profile.parents.joinToString(", ")), style = MaterialTheme.typography.bodyMedium)
                                }
                                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (profile.parents.size >= 2) OutlinedButton(onClick = onSwapParents) { Text(stringResource(R.string.vf_review_swap)) }
                                    OutlinedButton(onClick = onSpeakTheRest) { Text(stringResource(R.string.vf_review_speak)) }
                                }
                            }
                        }
                    }
                    review.byPage.forEach { (page, items) ->
                        item(key = "page-$page") {
                            Text(
                                stringResource(R.string.vf_review_page, page + 1),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        items(items, key = { it.id }) { item -> ReviewRow(item, onAction, onEdit = { editing = item.id }) }
                    }
                }
                if (profile?.cloudStep == true) {
                    Text(stringResource(R.string.vf_profile_not_cloud), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.vf_review_all_note), style = MaterialTheme.typography.bodySmall)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                    OutlinedButton(onClick = onApplyAll) { Text(stringResource(R.string.vf_review_apply_all)) }
                    Button(onClick = onApply, enabled = review.acceptedCount > 0) {
                        Text(stringResource(R.string.vf_review_apply, review.acceptedCount))
                    }
                }
            }
        }
    }
    val edited = review.items.firstOrNull { it.id == editing }
    if (edited != null) {
        EditValueDialog(edited, onSave = { value, option -> onAction(ReviewAction.Edit(edited.id, value, option)); editing = null }, onDismiss = { editing = null })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewRow(item: ReviewItem, onAction: (ReviewAction) -> Unit, onEdit: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (item.accepted) colors.surfaceVariant else colors.surface),
        border = if (item.accepted) null else androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(item.label, style = MaterialTheme.typography.labelLarge)
            Text(item.value, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (item.flagged) {
                Text(stringResource(R.string.vf_review_check), style = MaterialTheme.typography.labelMedium, color = colors.error, fontWeight = FontWeight.Bold)
            }
            val source = item.source
            Text(
                when {
                    source != null -> stringResource(R.string.vf_review_source, source.person, source.field)
                    item.quote.isBlank() -> stringResource(R.string.vf_review_no_quote)
                    else -> stringResource(R.string.vf_review_quote, item.quote)
                },
                style = MaterialTheme.typography.bodySmall,
            )
            item.other?.let { other ->
                Text(
                    stringResource(if (other.source != null) R.string.vf_review_other_saved else R.string.vf_review_other_spoken, other.value),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!item.accepted) Text(stringResource(R.string.vf_review_skipped), style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { onAction(ReviewAction.Toggle(item.id)) }) {
                    Text(stringResource(if (item.accepted) R.string.vf_review_skip else R.string.vf_review_accept))
                }
                if (item.other != null) {
                    TextButton(onClick = { onAction(ReviewAction.UseOther(item.id)) }) { Text(stringResource(R.string.vf_review_use_other)) }
                }
                TextButton(onClick = onEdit) { Text(stringResource(R.string.vf_review_edit)) }
            }
        }
    }
}

/** A text field for a text, a list of the options for a choice. The value is saved only in memory. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditValueDialog(item: ReviewItem, onSave: (String, Int?) -> Unit, onDismiss: () -> Unit) {
    var text by remember(item.id) { mutableStateOf(item.value) }
    var option by remember(item.id) { mutableStateOf(item.option) }
    val isText = item.target.kind == TargetKind.TEXT
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.vf_review_edit_title, item.label)) },
        text = {
            if (isText) {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth())
            } else {
                Column {
                    item.target.options.forEachIndexed { i, o ->
                        Row(
                            Modifier.fillMaxWidth().selectable(selected = option == i, role = Role.RadioButton, onClick = { option = i; text = o.label }),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == i, onClick = null)
                            Text(o.label, Modifier.padding(start = 8.dp, top = 12.dp, bottom = 12.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(text, option) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
