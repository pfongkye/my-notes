package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R

/** Asked when a single PDF is shared to the app and the forms module is on. The answer is never remembered. */
@Composable
fun ShareTargetDialog(
    onNotes: () -> Unit,
    onForms: () -> Unit,
    onDismiss: () -> Unit,
    /** The third choice, shown only while the Learn module is on (R21.4). Null hides it. */
    onLearn: (() -> Unit)? = null,
    /** False when the share is not a single PDF, so Forms is not offered. */
    showForms: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (onLearn != null) R.string.learn_ingest_share_title else R.string.share_target_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onNotes, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.share_target_notes))
                }
                Text(stringResource(R.string.share_target_notes_hint), style = MaterialTheme.typography.bodySmall)
                if (showForms) {
                    OutlinedButton(onClick = onForms, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.share_target_forms))
                    }
                    Text(stringResource(R.string.share_target_forms_hint), style = MaterialTheme.typography.bodySmall)
                }
                if (onLearn != null) {
                    OutlinedButton(onClick = onLearn, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.learn_ingest_share_learn))
                    }
                    Text(stringResource(R.string.learn_ingest_share_learn_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
