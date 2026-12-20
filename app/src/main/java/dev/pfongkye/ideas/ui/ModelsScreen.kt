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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.ondevice.BenchmarkBackend
import dev.pfongkye.ideas.ai.ondevice.ChunkTranscript
import dev.pfongkye.ideas.ai.ondevice.CatalogueModel
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadKeys
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.TestFailure
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionResult
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionState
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
    val onTestTranscribe: (captureId: String, modelId: String) -> Unit,
    val onCancelTest: () -> Unit,
    val onCloseTest: () -> Unit,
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
            TestTranscriptionCard(state, actions)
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
            text = { Text(stringResource(R.string.models_delete_all_message, localizedBytes(state.usedBytes))) },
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
            Text(stringResource(R.string.models_device_used, localizedBytes(state.usedBytes)), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.models_device_storage, localizedBytes(state.freeBytes)), style = MaterialTheme.typography.bodySmall)
            Text(
                stringResource(
                    R.string.models_device_ram,
                    localizedBytes(state.totalRamBytes),
                    localizedBytes(state.availableRamBytes),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(R.string.models_device_thermal, thermalLabel(state.thermal)),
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
                stringResource(if (state.tokenSaved) R.string.models_token_saved else R.string.models_token_none),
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
    val downloading = row.isDownloading
    val needsToken = model.hfTokenRequired && !state.tokenSaved
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(model.displayName, style = MaterialTheme.typography.titleSmall)
            val size = installed?.bytes ?: model.expectedSizeBytes
            Text(
                listOfNotNull(
                    stringResource(taskLabel(model)),
                    size?.let { localizedBytes(it) },
                    model.minRamGb?.let { stringResource(R.string.models_min_ram, it) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            if (row.lacksRam) {
                Text(stringResource(R.string.models_low_ram), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Text(
                when {
                    installed != null -> stringResource(R.string.models_state_installed, localizedBytes(installed.bytes))
                    downloading -> stringResource(R.string.models_state_downloading)
                    partial != null -> stringResource(R.string.models_state_partial, localizedBytes(partial.bytes))
                    else -> stringResource(R.string.models_state_not_installed)
                },
                style = MaterialTheme.typography.labelMedium,
            )
            when (val d = row.download) {
                is DownloadStatus.Running -> {
                    val fraction = d.progressFraction()
                    if (fraction != null) {
                        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Text(
                            stringResource(
                                R.string.models_progress,
                                localizedBytes(d.bytes),
                                localizedBytes(d.total),
                                d.progressPercent() ?: 0,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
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
            row.benchmark?.let { BenchmarkResultBlock(benchmarkReport(it)) }
            if (state.benchmarkRunning?.modelId == model.id) {
                Text(
                    stringResource(R.string.models_benchmark_running, state.benchmarkRunning.stage),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (installed == null && !downloading) {
                    Button(enabled = row.canDownload(state.tokenSaved), onClick = { actions.onDownload(model) }) {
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
                        OutlinedButton(enabled = state.benchmarkRunning == null && !state.transcription.isRunning, onClick = { actions.onBenchmark(model) }) {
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
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.models_delete_title, model.displayName)) },
            text = { Text(stringResource(R.string.models_delete_message, localizedBytes(row.freedBytes))) },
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

/** Transcribes a voice capture with the installed model and shows speed and, when a cloud transcript exists, the difference. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestTranscriptionCard(state: ModelsUiState, actions: ModelsActions) {
    val small = MaterialTheme.typography.bodySmall
    val transcription = state.transcription
    val context = LocalContext.current
    val busy = transcription.isRunning || state.benchmarkRunning != null
    var chosenModel by remember { mutableStateOf<String?>(null) }
    val testModel = state.testModels.firstOrNull { it.id == chosenModel } ?: state.testModels.firstOrNull()
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.models_test_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.models_test_intro), style = small)
            when {
                !state.testReady -> Text(stringResource(R.string.models_test_no_model), style = small)
                state.testCaptures.isEmpty() -> Text(stringResource(R.string.models_test_no_captures), style = small)
                else -> {
                    if (state.testModels.size > 1) {
                        Text(stringResource(R.string.models_test_model_label), style = MaterialTheme.typography.labelMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            state.testModels.forEach { model ->
                                FilterChip(
                                    selected = model.id == testModel?.id,
                                    enabled = !busy,
                                    onClick = { chosenModel = model.id },
                                    label = { Text(model.displayName) },
                                )
                            }
                        }
                    }
                    state.testCaptures.forEach { capture ->
                    val running = (transcription as? TestTranscriptionState.Running)?.captureId == capture.captureId
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(testCaptureLabel(formatDate(context, capture.createdAt), capture.durationMs), style = small)
                        if (running) {
                            OutlinedButton(onClick = actions.onCancelTest) { Text(stringResource(R.string.action_cancel)) }
                        } else {
                            OutlinedButton(
                                enabled = !busy && testModel != null,
                                onClick = { testModel?.let { actions.onTestTranscribe(capture.captureId, it.id) } },
                            ) { Text(stringResource(R.string.models_test_run)) }
                        }
                    }
                    }
                }
            }
            when (transcription) {
                TestTranscriptionState.Idle -> Unit
                is TestTranscriptionState.Running -> {
                    if (transcription.total > 0) {
                        LinearProgressIndicator(progress = { transcription.done.toFloat() / transcription.total }, modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.models_test_progress, transcription.done, transcription.total), style = small)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.models_test_preparing), style = small)
                    }
                }
                is TestTranscriptionState.Failed -> {
                    Text(stringResource(testFailureLabel(transcription.reason)), style = small, color = MaterialTheme.colorScheme.error)
                    OutlinedButton(onClick = actions.onCloseTest) { Text(stringResource(R.string.action_close)) }
                }
                is TestTranscriptionState.Done -> {
                    TestResultBlock(transcription.result, state)
                    OutlinedButton(onClick = actions.onCloseTest) { Text(stringResource(R.string.action_close)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TestResultBlock(result: TestTranscriptionResult, state: ModelsUiState) {
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.models_test_result), style = MaterialTheme.typography.labelMedium)
        result.modelId?.let { id ->
            Text(stringResource(R.string.models_test_model_used, state.modelName(id)), style = small)
        }
        Text(stringResource(R.string.models_test_audio, result.audioSeconds), style = small)
        Text(stringResource(R.string.models_test_elapsed, result.elapsedSeconds), style = small)
        result.realTimeFactor?.let { Text(stringResource(R.string.models_test_rtf, it), style = small) }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TestTranscriptColumn(R.string.models_test_on_device, result.text, Modifier.widthIn(min = 130.dp).weight(1f))
        result.cloudText?.let { TestTranscriptColumn(R.string.models_test_cloud, it, Modifier.widthIn(min = 130.dp).weight(1f)) }
    }
    if (result.chunks.isNotEmpty()) TestChunks(result.chunks)
    if (result.cloudText == null) {
        Text(stringResource(R.string.models_test_no_cloud), style = small)
    } else if (result.wer != null) {
        Text(stringResource(R.string.models_test_wer, result.wer * 100), style = small)
        Text(stringResource(R.string.models_test_wer_note), style = small)
    }
}

@Composable
private fun TestChunks(chunks: List<ChunkTranscript>) {
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.models_test_chunks_title), style = MaterialTheme.typography.labelMedium)
        Text(stringResource(R.string.models_test_chunks_note), style = small)
        chunks.forEach { chunk ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.models_test_chunk_header, chunk.index + 1, chunkRangeLabel(chunk.startMs, chunk.endMs)),
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(chunk.text.ifBlank { stringResource(R.string.models_test_empty) }, style = small)
                Text(
                    if (chunk.joinOffset != null) {
                        stringResource(R.string.models_test_chunk_join, chunk.joinOffset, chunk.droppedWords)
                    } else {
                        stringResource(R.string.models_test_chunk_nothing, chunk.droppedWords)
                    },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
private fun TestTranscriptColumn(title: Int, text: String, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.labelMedium)
        Text(text.ifBlank { stringResource(R.string.models_test_empty) }, style = MaterialTheme.typography.bodySmall)
    }
}

private val TestTranscriptionState.isRunning: Boolean get() = this is TestTranscriptionState.Running

private fun testFailureLabel(reason: TestFailure): Int = when (reason) {
    TestFailure.BUSY -> R.string.models_test_error_busy
    TestFailure.LOW_MEMORY -> R.string.models_test_error_memory
    TestFailure.NO_MODEL -> R.string.models_test_error_no_model
    TestFailure.AUDIO -> R.string.models_test_error_audio
    TestFailure.OTHER -> R.string.models_test_error_other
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
    ModelDownloadKeys.ERROR_STORAGE -> R.string.models_error_storage
    ModelDownloadKeys.ERROR_UNVERIFIED -> R.string.models_error_unverified
    else -> R.string.models_error_http
}

@Composable
private fun thermalLabel(level: ThermalLevel): String = stringResource(
    when (level) {
        ThermalLevel.NONE -> R.string.models_thermal_none
        ThermalLevel.LIGHT -> R.string.models_thermal_light
        ThermalLevel.MODERATE -> R.string.models_thermal_moderate
        ThermalLevel.SEVERE -> R.string.models_thermal_severe
        ThermalLevel.CRITICAL -> R.string.models_thermal_critical
    },
)

/** The last benchmark in plain language: a verdict against the 60 s target, then the measured figures. */
@Composable
private fun BenchmarkResultBlock(report: BenchmarkReport) {
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.models_benchmark_title), style = MaterialTheme.typography.labelMedium)
        if (report.verdict == Verdict.FAILED) {
            Text(stringResource(R.string.models_benchmark_failed, report.failure ?: ""), style = small, color = MaterialTheme.colorScheme.error)
            return
        }
        val seconds = report.noteSeconds ?: 0.0
        Text(
            stringResource(
                when (report.verdict) {
                    Verdict.GOOD -> R.string.models_verdict_good
                    Verdict.SLOW -> R.string.models_verdict_slow
                    else -> R.string.models_verdict_too_slow
                },
                seconds,
            ),
            style = small,
            color = if (report.verdict == Verdict.GOOD) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
        )
        val backend = when {
            report.gpuFellBack -> R.string.models_bench_backend_cpu_fallback
            report.backend == BenchmarkBackend.GPU -> R.string.models_bench_backend_gpu
            else -> R.string.models_bench_backend_cpu
        }
        Text(stringResource(R.string.models_bench_backend, stringResource(backend)), style = small)
        Text(stringResource(R.string.models_bench_load, report.loadSeconds), style = small)
        Text(stringResource(R.string.models_bench_first, report.firstTokenSeconds), style = small)
        Text(stringResource(R.string.models_bench_speed, report.tokensPerSecond), style = small)
        Text(stringResource(R.string.models_bench_memory, localizedBytes(report.peakMemoryBytes)), style = small)
        Text(
            stringResource(R.string.models_bench_thermal, thermalLabel(report.thermalBefore), thermalLabel(report.thermalAfter)),
            style = small,
        )
    }
}

@Composable
private fun localizedBytes(bytes: Long): String =
    DeviceInfo.formatBytes(bytes, LocalConfiguration.current.locales[0])
