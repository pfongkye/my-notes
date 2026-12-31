package dev.pfongkye.ideas.ui

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.capture.ReceiptShareActivity
import dev.pfongkye.ideas.expenses.imports.ImportSummary
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderState
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The result of an import as a sentence: "2 receipts imported, reading in background. 1 already imported." */
fun importFeedbackText(context: Context, summary: ImportSummary): String = ReceiptShareActivity.summaryText(context, summary)

/**
 * The confirmation of an import as a card with its text. The share target shows the same sentence as a toast, because
 * it has no screen of its own; this card shows the sentence where there is one (the last check of the watched folder).
 */
@Composable
fun ImportFeedback(text: String, modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.inverseSurface) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.inverseOnSurface)
    }
}

/** A readable name of the chosen tree: the last part of its document id ("primary:Download/Receipts" shows "Download/Receipts"). */
internal fun folderLabel(treeUri: String): String {
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(Uri.parse(treeUri)) }.getOrNull() ?: return treeUri
    return id.substringAfter(':', id).ifEmpty { id }
}

/**
 * The "Receipt folder" section of the expenses settings: choose, change or stop watching a folder, check now, and the
 * automatic check. The permission prompt (folder picker) is the caller's: [onPick] opens it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReceiptFolderSection(
    state: ReceiptFolderState,
    onPick: () -> Unit,
    onRemove: () -> Unit,
    onCheckNow: () -> Unit,
    onAuto: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val set = state.treeUri != null
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.receipt_folder_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.receipt_folder_intro), style = MaterialTheme.typography.bodySmall)
            Text(
                state.treeUri?.let { stringResource(R.string.receipt_folder_current, folderLabel(it)) } ?: stringResource(R.string.receipt_folder_none),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (state.status == ReceiptFolderStatus.NEEDS_REPICK) {
                Text(stringResource(R.string.receipt_folder_repick), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            if (set) {
                val last = if (state.lastCheckAt > 0) {
                    val time = Instant.ofEpochMilli(state.lastCheckAt).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(appLocale()))
                    val result = state.lastResult?.takeUnless { it.isEmpty }?.let { importFeedbackText(context, it) } ?: stringResource(R.string.receipt_folder_nothing_new)
                    stringResource(R.string.receipt_folder_last, time, result)
                } else {
                    stringResource(R.string.receipt_folder_never)
                }
                Text(if (state.checking) stringResource(R.string.receipt_folder_checking) else last, style = MaterialTheme.typography.bodySmall)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPick) { Text(stringResource(if (set) R.string.receipt_folder_change else R.string.receipt_folder_pick)) }
                if (set) {
                    OutlinedButton(onClick = onCheckNow, enabled = !state.checking && state.status == ReceiptFolderStatus.OK) {
                        Text(stringResource(R.string.receipt_folder_check_now))
                    }
                    TextButton(onClick = onRemove) { Text(stringResource(R.string.receipt_folder_remove)) }
                }
            }
            if (set) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.receipt_folder_auto), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.receipt_folder_auto_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = state.autoCheck, onCheckedChange = onAuto)
                }
            }
        }
    }
}
