package dev.pfongkye.ideas.backupspike

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R

/** Settings > Backup (experimental). Wires [BackupSpikeScreen] to the folder picker and the view model. */
@Composable
fun BackupSpikeRoute(onBack: () -> Unit) {
    val viewModel: BackupSpikeViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), viewModel::onFolderPicked)
    // Every time the screen opens: is the saved folder still allowed and listable?
    LaunchedEffect(Unit) { viewModel.refresh() }
    BackupSpikeScreen(
        state = state,
        onChooseFolder = { picker.launch(null) },
        onWrite = viewModel::writeTestFiles,
        onVerify = viewModel::verify,
        onBack = onBack,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupSpikeScreen(
    state: BackupSpikeState,
    onChooseFolder: () -> Unit,
    onWrite: () -> Unit,
    onVerify: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_spike_title)) },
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
            Text(stringResource(R.string.backup_spike_intro), style = MaterialTheme.typography.bodyMedium)
            val busy = state.phase != SpikePhase.IDLE
            OutlinedButton(onClick = onChooseFolder, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backup_spike_choose))
            }
            FolderCard(state)
            Button(onClick = onWrite, enabled = !busy && state.permission == PermissionStatus.KEPT, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backup_spike_write))
            }
            Button(onClick = onVerify, enabled = !busy && state.permission == PermissionStatus.KEPT, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backup_spike_verify))
            }
            if (busy) {
                Text(
                    stringResource(
                        if (state.phase == SpikePhase.WRITING) R.string.backup_spike_writing else R.string.backup_spike_verifying,
                        SpikeMath.megabytes(state.progress),
                        SpikeMath.megabytes(state.progressTotal),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(
                    progress = { if (state.progressTotal > 0) state.progress.toFloat() / state.progressTotal else 0f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ResultCard(state)
        }
    }
}

@Composable
private fun FolderCard(state: BackupSpikeState) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (state.permission == PermissionStatus.NO_FOLDER) {
                Text(stringResource(R.string.backup_spike_no_folder), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Text(stringResource(R.string.backup_spike_provider), style = MaterialTheme.typography.titleSmall)
            Text(state.authority.orEmpty(), style = MaterialTheme.typography.bodyMedium)
            state.providerLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                stringResource(
                    when (state.permission) {
                        PermissionStatus.KEPT -> R.string.backup_spike_permission_kept
                        else -> R.string.backup_spike_permission_lost
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            state.listable?.let {
                Text(
                    stringResource(if (it) R.string.backup_spike_listing_ok else R.string.backup_spike_listing_failed),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun ResultCard(state: BackupSpikeState) {
    val write = state.write
    val verify = state.verify
    val error = state.error
    if (write == null && verify == null && error == null) return
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            write?.let {
                Text(
                    stringResource(
                        R.string.backup_spike_write_result,
                        SpikeMath.megabytes(it.bytes),
                        SpikeMath.megabytes(SpikeMath.bytesPerSecond(it.bytes, it.nanos)),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            verify?.let {
                Text(
                    stringResource(
                        R.string.backup_spike_verify_result,
                        SpikeMath.megabytes(SpikeMath.bytesPerSecond(it.bytes, it.nanos)),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                val allOk = it.smallOk && it.largeOk
                Text(
                    stringResource(if (allOk) R.string.backup_spike_hash_ok else R.string.backup_spike_hash_bad),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (allOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            error?.let {
                Text(
                    stringResource(
                        when (it.kind) {
                            SpikeErrorKind.FOLDER -> R.string.backup_spike_error_folder
                            SpikeErrorKind.WRITE -> R.string.backup_spike_error_write
                            SpikeErrorKind.VERIFY -> R.string.backup_spike_error_verify
                        },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                Text(it.detail, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
