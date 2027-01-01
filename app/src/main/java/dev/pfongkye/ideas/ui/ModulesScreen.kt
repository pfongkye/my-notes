package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import android.text.format.Formatter
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.modules.AppModule

/** Settings > Modules: one switch per optional module. Turning one off hides its tab and keeps its data. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModulesScreen(
    enabledIds: Set<String>,
    onToggle: (AppModule, Boolean) -> Unit,
    onBack: () -> Unit,
    /** Bytes stored by the PDF forms module. */
    pdfBytes: Long = 0,
    onDeleteAllPdf: () -> Unit = {},
    onDeleteAllExpenses: () -> Unit = {},
    onOpenLearnSettings: () -> Unit = {},
) {
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteExpenses by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.modules_title)) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.modules_intro), style = MaterialTheme.typography.bodyMedium)
            AppModule.optional.forEach { module ->
                ModuleCard(module, module.id in enabledIds, onChange = { onToggle(module, it) }) {
                    if (module == AppModule.PDF_FORMS) {
                        val size = Formatter.formatShortFileSize(LocalContext.current, pdfBytes)
                        Text(stringResource(R.string.pdf_module_storage, size), style = MaterialTheme.typography.labelMedium)
                        OutlinedButton(onClick = { confirmDeleteAll = true }, enabled = pdfBytes > 0, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.pdf_delete_all_button))
                        }
                    }
                    if (module == AppModule.LEARN) {
                        OutlinedButton(onClick = onOpenLearnSettings, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.learn_module_settings_button))
                        }
                    }
                    if (module == AppModule.EXPENSES) {
                        OutlinedButton(onClick = { confirmDeleteExpenses = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.expense_delete_all_button))
                        }
                    }
                }
            }
        }
    }
    if (confirmDeleteExpenses) {
        AlertDialog(
            onDismissRequest = { confirmDeleteExpenses = false },
            title = { Text(stringResource(R.string.expense_delete_all_title)) },
            text = { Text(stringResource(R.string.expense_delete_all_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDeleteExpenses = false; onDeleteAllExpenses() }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteExpenses = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.pdf_delete_all_title)) },
            text = { Text(stringResource(R.string.pdf_delete_all_body, Formatter.formatShortFileSize(LocalContext.current, pdfBytes))) },
            confirmButton = {
                TextButton(onClick = { confirmDeleteAll = false; onDeleteAllPdf() }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun ModuleCard(module: AppModule, enabled: Boolean, onChange: (Boolean) -> Unit, extra: @Composable ColumnScope.() -> Unit = {}) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(module.title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(module.description), style = MaterialTheme.typography.bodySmall)
                if (module.comingSoon) {
                    Text(
                        stringResource(R.string.module_coming_soon),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                extra()
            }
            Switch(checked = enabled, onCheckedChange = onChange, modifier = Modifier.padding(start = 12.dp))
        }
    }
}
