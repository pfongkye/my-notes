package dev.pfongkye.ideas.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.capture.RecordingService
import dev.pfongkye.ideas.data.CaptureStatus
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val recorder by RecorderState.state.collectAsStateWithLifecycle()
    val captures by viewModel.captures.collectAsStateWithLifecycle()
    val playingId by viewModel.playingId.collectAsStateWithLifecycle()

    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var captureToDelete by remember { mutableStateOf<CaptureItem?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result[Manifest.permission.RECORD_AUDIO] == true) pendingAction?.invoke()
        pendingAction = null
    }

    fun withMicPermission(action: () -> Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            action()
        } else {
            pendingAction = action
            permissionLauncher.launch(
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS),
            )
        }
    }

    // The service can only be re-armed while the app is visible (see RecordingService).
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (viewModel.settings.headsetTriggerEnabled && granted && !RecorderState.state.value.armed) {
            RecordingService.send(context, RecordingService.ACTION_ARM)
        }
    }

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recorder.recording) {
        while (recorder.recording) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Ideas") }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RecordCard(
                recording = recorder.recording,
                elapsedMs = now - recorder.startedAtElapsedMs,
                error = recorder.error,
                onToggle = {
                    withMicPermission { RecordingService.send(context, RecordingService.ACTION_TOGGLE) }
                },
            )

            HeadsetTriggerCard(
                enabled = recorder.armed,
                lastKey = recorder.lastMediaKey,
                onChange = { enable ->
                    if (enable) {
                        withMicPermission { RecordingService.send(context, RecordingService.ACTION_ARM) }
                    } else {
                        RecordingService.send(context, RecordingService.ACTION_DISARM)
                    }
                },
            )

            Text("Captures", style = MaterialTheme.typography.titleMedium)
            if (captures.isEmpty()) {
                Text(
                    "Nothing yet. Tap Record, or use the widget or quick-settings tile.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                items(captures, key = { it.id }) { item ->
                    CaptureRow(
                        item = item,
                        playing = playingId == item.id,
                        onPlay = { viewModel.togglePlayback(item) },
                        onDelete = { captureToDelete = item },
                    )
                }
            }
        }
    }

    captureToDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { captureToDelete = null },
            title = { Text("Delete capture?") },
            text = { Text("The recording and everything derived from it will be removed.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(item)
                    captureToDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { captureToDelete = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun RecordCard(
    recording: Boolean,
    elapsedMs: Long,
    error: String?,
    onToggle: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onToggle, modifier = Modifier.fillMaxWidth()) {
                Text(if (recording) "Stop  ${formatDuration(elapsedMs)}" else "Record")
            }
            if (error != null) {
                Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun HeadsetTriggerCard(
    enabled: Boolean,
    lastKey: String?,
    onChange: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Headset button", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Press the play/pause button on your earbuds to start and stop. " +
                            "Keeps a notification showing while on.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = enabled, onCheckedChange = onChange)
            }
            Text(
                "Last button event: ${lastKey ?: "none yet"}",
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun CaptureRow(
    item: CaptureItem,
    playing: Boolean,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    DateUtils.formatDateTime(
                        LocalContext.current,
                        item.createdAt,
                        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(statusText(item), style = MaterialTheme.typography.bodySmall)
                item.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (item.audioFile != null && item.durationMs != null) {
                OutlinedButton(onClick = onPlay) { Text(if (playing) "Stop" else "Play") }
            }
            TextButton(onClick = onDelete) { Text("Delete") }
        }
    }
}

private fun statusText(item: CaptureItem): String {
    val duration = item.durationMs?.let { formatDuration(it) }
    val status = when (item.status) {
        CaptureStatus.RECORDING -> "Recording"
        CaptureStatus.QUEUED -> "Saved, waiting to be processed"
        CaptureStatus.PROCESSING -> "Processing"
        CaptureStatus.DONE -> "Done"
        CaptureStatus.FAILED -> "Failed"
    }
    return if (duration != null) "$duration · $status" else status
}

private fun formatDuration(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)
