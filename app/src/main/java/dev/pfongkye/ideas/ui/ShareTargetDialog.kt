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
fun ShareTargetDialog(onNotes: () -> Unit, onForms: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_target_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onNotes, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.share_target_notes))
                }
                Text(stringResource(R.string.share_target_notes_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onForms, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.share_target_forms))
                }
                Text(stringResource(R.string.share_target_forms_hint), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
