package dev.pfongkye.ideas.ui

import android.Manifest
import android.app.LocaleManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.LocaleList
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.capture.RecordingService
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.LanguageChoice
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val recorder by RecorderState.state.collectAsStateWithLifecycle()
    val captures by viewModel.captures.collectAsStateWithLifecycle()
    val playingId by viewModel.playingId.collectAsStateWithLifecycle()

    var appLanguage by remember {
        mutableStateOf(
            LanguageChoice.fromTag(
                context.getSystemService(LocaleManager::class.java).applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language,
            ),
        )
    }
    var speechLanguage by remember { mutableStateOf(viewModel.settings.speechLanguage) }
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
        topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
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

            LanguageCard(
                appLanguage = appLanguage,
                speechLanguage = speechLanguage,
                onAppLanguage = { choice ->
                    appLanguage = choice
                    val locales = choice.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
                    context.getSystemService(LocaleManager::class.java).applicationLocales = locales
                },
                onSpeechLanguage = { choice ->
                    speechLanguage = choice
                    viewModel.settings.speechLanguage = choice
                },
            )

            Text(stringResource(R.string.captures_title), style = MaterialTheme.typography.titleMedium)
            if (captures.isEmpty()) {
                Text(
                    stringResource(R.string.captures_empty),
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
            title = { Text(stringResource(R.string.delete_title)) },
            text = { Text(stringResource(R.string.delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(item)
                    captureToDelete = null
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { captureToDelete = null }) { Text(stringResource(R.string.action_cancel)) }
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
                Text(
                    if (recording) {
                        stringResource(R.string.record_stop_with_time, formatDuration(elapsedMs))
                    } else {
                        stringResource(R.string.action_record)
                    },
                )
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
                    Text(stringResource(R.string.headset_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.headset_description),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = enabled, onCheckedChange = onChange)
            }
            Text(
                stringResource(R.string.headset_last_event, lastKey ?: stringResource(R.string.headset_none_yet)),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun LanguageCard(
    appLanguage: LanguageChoice,
    speechLanguage: LanguageChoice,
    onAppLanguage: (LanguageChoice) -> Unit,
    onSpeechLanguage: (LanguageChoice) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LanguageSelector(stringResource(R.string.language_app_title), appLanguage, onAppLanguage)
            LanguageSelector(stringResource(R.string.language_speech_title), speechLanguage, onSpeechLanguage)
        }
    }
}

@Composable
private fun LanguageSelector(
    title: String,
    selected: LanguageChoice,
    onSelect: (LanguageChoice) -> Unit,
) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    Row(modifier = Modifier.fillMaxWidth().selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        LanguageChoice.entries.forEach { choice ->
            Row(
                modifier = Modifier
                    .weight(1f)
                    .selectable(selected = choice == selected, onClick = { onSelect(choice) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = choice == selected, onClick = null)
                Text(
                    stringResource(
                        when (choice) {
                            LanguageChoice.AUTO -> R.string.language_auto
                            LanguageChoice.EN -> R.string.language_english
                            LanguageChoice.FR -> R.string.language_french
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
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
                Text(statusText(item, LocalContext.current), style = MaterialTheme.typography.bodySmall)
                item.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (item.audioFile != null && item.durationMs != null) {
                OutlinedButton(onClick = onPlay) { Text(stringResource(if (playing) R.string.action_stop else R.string.action_play)) }
            }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.action_delete)) }
        }
    }
}

private fun statusText(item: CaptureItem, context: Context): String {
    val duration = item.durationMs?.let { formatDuration(it) }
    val status = context.getString(
        when (item.status) {
            CaptureStatus.RECORDING -> R.string.status_recording
            CaptureStatus.QUEUED -> R.string.status_queued
            CaptureStatus.PROCESSING -> R.string.status_processing
            CaptureStatus.DONE -> R.string.status_done
            CaptureStatus.FAILED -> R.string.status_failed
        },
    )
    return if (duration != null) "$duration · $status" else status
}

private fun formatDuration(ms: Long): String = DateUtils.formatElapsedTime(ms.coerceAtLeast(0) / 1000)
