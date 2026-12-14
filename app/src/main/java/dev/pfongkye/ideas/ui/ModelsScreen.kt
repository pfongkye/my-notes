package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.ondevice.BenchmarkMath
import dev.pfongkye.ideas.ai.ondevice.CatalogueModel
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmark
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadKeys
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.ThermalLevel
import dev.pfongkye.ideas.ai.ondevice.Verdict

class ModelsActions(
    val onBack: () -> Unit,
    val onDownload: (CatalogueModel) -> Unit,
    val onCancelDownload: (CatalogueModel) -> Unit,
    val onDelete: (CatalogueModel) -> Unit,
    val onDeleteAll: () -> Unit,
    val onLicenseAccepted: (CatalogueModel, Boolean) -> Unit,
    val onSaveToken: (String) -> Unit,
    val onRemoveToken: () -> Unit,
    val onAllowMobileData: (Boolean) -> Unit,
    val onBenchmark: (CatalogueModel) -> Unit,
    val onCancelBenchmark: () -> Unit,
)

/** The "AI models" settings screen: download, benchmark and remove on-device models. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModelsScreen(state: ModelsUiState, actions: ModelsActions) {
    var confirmDeleteAll by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.models_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.models_intro), style = MaterialTheme.typography.bodySmall)
            DeviceCard(state)
            OptionsCard(state, actions)
            state.rows.forEach { row -> ModelCard(row, state, actions) }
            OutlinedButton(
                enabled = state.usedBytes > 0,
                onClick = { confirmDeleteAll = true },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.models_delete_all)) }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.models_delete_all)) },
            text = { Text(stringResource(R.string.models_delete_all_message, DeviceInfo.formatBytes(state.usedBytes))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDeleteAll = false
                    actions.onDeleteAll()
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteAll = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun DeviceCard(state: ModelsUiState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.models_device_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.models_device_used, DeviceInfo.formatBytes(state.usedBytes)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.models_device_storage, DeviceInfo.formatBytes(state.freeBytes)), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(
                    R.string.models_device_ram,
                    DeviceInfo.formatBytes(state.totalRamBytes),
                    DeviceInfo.formatBytes(state.availableRamBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(
                    R.string.models_device_thermal,
                    stringResource(
                        when (state.thermal) {
                            ThermalLevel.NONE -> R.string.models_thermal_none
                            ThermalLevel.LIGHT -> R.string.models_thermal_light
                            ThermalLevel.MODERATE -> R.string.models_thermal_moderate
                            ThermalLevel.SEVERE -> R.string.models_thermal_severe
                            ThermalLevel.CRITICAL -> R.string.models_thermal_critical
                        },
                    ),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun OptionsCard(state: ModelsUiState, actions: ModelsActions) {
    var token by remember { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.models_mobile_data_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.models_mobile_data_description), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = state.allowMobileData, onCheckedChange = actions.onAllowMobileData)
            }
            Text(stringResource(R.string.models_token_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.models_token_description), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(if (state.tokenSaved) R.string.settings_key_saved else R.string.settings_key_none),
                style = MaterialTheme.typography.labelMedium,
            )
            // Not persisted and cleared after save, like the API keys.
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text(stringResource(R.string.models_token_field)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = token.isNotBlank(), onClick = {
                    actions.onSaveToken(token)
                    token = ""
                }) { Text(stringResource(R.string.action_save)) }
                OutlinedButton(enabled = state.tokenSaved, onClick = actions.onRemoveToken) {
                    Text(stringResource(R.string.action_remove))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCard(row: ModelRow, state: ModelsUiState, actions: ModelsActions) {
    val model = row.model
    var confirmDelete by remember(model.id) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val installed = row.file as? ModelFileState.Installed
    val partial = row.file as? ModelFileState.Partial
    val downloading = row.download is DownloadStatus.Running || row.download is DownloadStatus.Waiting
    val needsToken = model.hfTokenRequired && !state.tokenSaved
    val needsLicense = model.licenseGated && !row.licenseAccepted
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.titleSmall)
            val size = installed?.bytes ?: model.expectedSizeBytes
            Text(
                listOfNotNull(
                    stringResource(taskLabel(model)),
                    size?.let { DeviceInfo.formatBytes(it) },
                    model.minRamGb?.let { stringResource(R.string.models_min_ram, it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            if (row.lacksRam) {
                Text(stringResource(R.string.models_low_ram), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                when {
                    installed != null -> stringResource(R.string.models_state_installed, DeviceInfo.formatBytes(installed.bytes))
                    partial != null && !downloading -> stringResource(R.string.models_state_partial, DeviceInfo.formatBytes(partial.bytes))
                    else -> stringResource(R.string.models_state_not_installed)
                },
                style = MaterialTheme.typography.labelMedium,
            )
            when (val d = row.download) {
                is DownloadStatus.Running -> {
                    if (d.total > 0) {
                        LinearProgressIndicator(progress = { (d.bytes.toFloat() / d.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        Text("${DeviceInfo.formatBytes(d.bytes)} / ${DeviceInfo.formatBytes(d.total)}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                DownloadStatus.Waiting -> Text(
                    stringResource(if (state.allowMobileData) R.string.models_waiting_network else R.string.models_waiting_wifi),
                    style = MaterialTheme.typography.bodySmall,
                )
                is DownloadStatus.Failed -> Text(
                    stringResource(downloadErrorLabel(d.error)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
                DownloadStatus.Idle -> Unit
            }
            if (installed == null && model.licenseGated) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = row.licenseAccepted, onCheckedChange = { actions.onLicenseAccepted(model, it) })
                    Text(stringResource(R.string.models_license_accept, model.licenseName), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (installed == null && needsToken) {
                Text(stringResource(R.string.models_needs_token), style = MaterialTheme.typography.bodySmall)
            }
            row.benchmark?.let { Text(benchmarkSummary(it), style = MaterialTheme.typography.bodySmall) }
            if (state.benchmarkRunning?.modelId == model.id) {
                Text(
                    stringResource(R.string.models_benchmark_running, state.benchmarkRunning.stage),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed == null && !downloading) {
                    Button(enabled = !needsToken && !needsLicense, onClick = { actions.onDownload(model) }) {
                        Text(stringResource(if (partial != null) R.string.models_resume else R.string.models_download))
                    }
                }
                if (downloading) {
                    OutlinedButton(onClick = { actions.onCancelDownload(model) }) { Text(stringResource(R.string.action_cancel)) }
                }
                if (installed != null && model.benchmarkSupported) {
                    if (state.benchmarkRunning?.modelId == model.id) {
                        OutlinedButton(onClick = actions.onCancelBenchmark) { Text(stringResource(R.string.action_cancel)) }
                    } else {
                        OutlinedButton(enabled = state.benchmarkRunning == null, onClick = { actions.onBenchmark(model) }) {
                            Text(stringResource(R.string.models_benchmark))
                        }
                    }
                }
                if (installed != null || partial != null) {
                    OutlinedButton(onClick = { confirmDelete = true }) {
                        Text(stringResource(if (installed != null) R.string.models_delete else R.string.models_delete_partial))
                    }
                }
                TextButton(onClick = { uriHandler.openUri(model.licenseUrl) }) { Text(stringResource(R.string.models_license_link)) }
            }
            if (!model.benchmarkSupported && installed != null) {
                Text(stringResource(R.string.models_benchmark_later), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
    if (confirmDelete) {
        val bytes = (installed?.bytes ?: 0L) + (partial?.bytes ?: 0L)
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.models_delete_title, model.displayName)) },
            text = { Text(stringResource(R.string.models_delete_message, DeviceInfo.formatBytes(bytes))) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.onDelete(model)
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private fun taskLabel(model: CatalogueModel): Int = when (model.task) {
    dev.pfongkye.ideas.ai.ondevice.ModelTask.SPEECH_TO_TEXT -> R.string.models_task_stt
    dev.pfongkye.ideas.ai.ondevice.ModelTask.TEXT_IMAGE -> R.string.models_task_text_image
    dev.pfongkye.ideas.ai.ondevice.ModelTask.EMBEDDINGS -> R.string.models_task_embeddings
}

private fun downloadErrorLabel(error: String?): Int = when (error) {
    ModelDownloadKeys.ERROR_SPACE -> R.string.models_error_space
    ModelDownloadKeys.ERROR_AUTH -> R.string.models_error_auth
    ModelDownloadKeys.ERROR_CORRUPT -> R.string.models_error_corrupt
    ModelDownloadKeys.ERROR_NETWORK -> R.string.models_error_network
    else -> R.string.models_error_http
}

@Composable
private fun benchmarkSummary(result: dev.pfongkye.ideas.ai.ondevice.BenchmarkResult): String {
    val verdict = BenchmarkMath.verdict(result, ModelBenchmark.PROMPT_CHARS)
    if (verdict == Verdict.FAILED) return stringResource(R.string.models_benchmark_failed, result.failure ?: "")
    val seconds = BenchmarkMath.estimateNoteSeconds(result, ModelBenchmark.PROMPT_CHARS) ?: 0.0
    return stringResource(
        R.string.models_benchmark_summary,
        result.backend?.name ?: "",
        result.loadTimeMs / 1000.0,
        BenchmarkMath.averageDecodeTokensPerSecond(result),
        seconds,
        stringResource(
            when (verdict) {
                Verdict.GOOD -> R.string.models_verdict_good
                Verdict.SLOW -> R.string.models_verdict_slow
                else -> R.string.models_verdict_too_slow
            },
        ),
    )
}
