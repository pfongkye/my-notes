package dev.pfongkye.ideas.learn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.openrouter.PriceFormat
import dev.pfongkye.ideas.ui.providerLabel

/** Choosing Allow cloud while the global switch is on (R27.1). Nothing changes until the user confirms. */
@Composable
fun LearnAllowCloudDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.learn_allow_cloud_title)) },
        text = { Text(stringResource(R.string.learn_allow_cloud_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.learn_allow_cloud_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Before the first cloud use of a provider: what is sent, to whom, and the estimated cost (R27.2). */
@Composable
fun LearnFirstUseDialog(state: LearnFirstUseUi, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val locale = LocalConfiguration.current.locales[0]
    val provider = stringResource(providerLabel(state.provider))
    // The estimate is in dollars for the sample document; PriceFormat formats per million tokens, so scale to one unit.
    val cost = state.costUsd?.let { PriceFormat.perMillion(it / 1_000_000.0, locale) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.learn_first_use_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.learn_first_use_sends, stepTitle(state.step)), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.learn_first_use_to, provider, state.model), style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (cost != null) stringResource(R.string.learn_first_use_cost, cost) else stringResource(R.string.learn_first_use_cost_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.learn_first_use_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun LearnDeleteAllDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.learn_delete_all_title)) },
        text = { Text(stringResource(R.string.learn_delete_all_body)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
