package dev.pfongkye.ideas.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.MediaKind

/** Runs [onStop] on every ON_STOP of the current lifecycle owner. */
@Composable
internal fun OnLifecycleStop(onStop: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStop by rememberUpdatedState(onStop)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) currentOnStop() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * Mixed capture composer (R2.3). Attach images, PDFs or text files, optionally record a voice
 * note, and save everything as one capture that becomes one card.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposerScreen(
    state: ComposerState,
    attach: AttachActions,
    onToggleVoice: () -> Unit,
    onDiscardVoice: () -> Unit,
    onRemove: (String) -> Unit,
    onSave: () -> Unit,
    onBack: () -> Unit,
    onStop: () -> Unit = {},
    onEditDrawing: (String) -> Unit = {},
    onKindChange: (CardKind) -> Unit = {},
) {
    OnLifecycleStop(onStop)
    val canSave = !state.saving && !state.recording && (state.attachments.isNotEmpty() || state.voiceDurationMs != null)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.composer_title), maxLines = 1) },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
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
            Text(stringResource(R.string.composer_intro), style = MaterialTheme.typography.bodyMedium)
            KindSelector(state.kind, onKindChange, enabled = !state.saving)
            Text(stringResource(R.string.composer_kind_hint), style = MaterialTheme.typography.bodySmall)
            AttachButtons(attach, enabled = state.canAttach, drawEnabled = state.canDraw)
            if (state.attachments.isEmpty()) {
                Text(stringResource(R.string.composer_no_attachments), style = MaterialTheme.typography.bodySmall)
            }
            state.attachments.forEach { AttachmentRow(it, onRemove = { onRemove(it.id) }, onEdit = { onEditDrawing(it.id) }) }
            VoiceCard(state, onToggleVoice, onDiscardVoice)
            state.message?.let {
                Text(stringResource(composerMessageText(it)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onSave, enabled = canSave, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.composer_save))
            }
        }
    }
}

internal fun composerMessageText(message: ComposerMessage): Int = when (message) {
    ComposerMessage.SOME_SKIPPED -> R.string.composer_some_skipped
    ComposerMessage.NOTHING_ADDED -> R.string.composer_nothing_added
    ComposerMessage.SAVE_FAILED -> R.string.import_failed
    ComposerMessage.RECORDER_BUSY -> R.string.composer_recorder_busy
    ComposerMessage.RECORD_FAILED -> R.string.composer_record_failed
    ComposerMessage.RECORDING_STOPPED -> R.string.composer_recording_stopped
}

/**
 * Take photo, pick images, pick files and draw. Shared by the library and the composer. Drawing
 * has its own flag because it stays inside the app and can run while a voice note records.
 */
@Composable
fun AttachButtons(attach: AttachActions, modifier: Modifier = Modifier, enabled: Boolean = true, drawEnabled: Boolean = true) {
    // Two rows of two, so each label gets about half the width and may wrap at large font sizes
    // instead of being cut off. Rows grow with the text and keep the 48dp touch target.
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            AttachButton(R.string.action_take_photo, attach.takePhoto, enabled)
            AttachButton(R.string.action_pick_images, attach.pickImages, enabled)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
            AttachButton(R.string.action_pick_files, attach.pickFiles, enabled)
            AttachButton(R.string.action_draw, attach.draw, drawEnabled)
        }
    }
}

@Composable
private fun RowScope.AttachButton(label: Int, onClick: () -> Unit, enabled: Boolean) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)) {
        Text(stringResource(label), textAlign = TextAlign.Center)
    }
}

@Composable
private fun AttachmentRow(attachment: Attachment, onRemove: () -> Unit, onEdit: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (attachment.kind == MediaKind.IMAGE) {
                val bitmap = rememberBitmap(attachment.id, 160, attachment.open)
                if (bitmap != null) {
                    FitThumbnail(bitmap = bitmap, contentDescription = null, maxWidth = 96.dp, maxHeight = 56.dp)
                } else {
                    Box(modifier = Modifier.size(56.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(attachment.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(if (attachment.drawing != null) R.string.media_drawing else mediaKindLabel(attachment.kind)), style = MaterialTheme.typography.labelSmall)
            }
            if (attachment.drawing != null) {
                TextButton(onClick = onEdit) { Text(stringResource(R.string.action_edit)) }
            }
            TextButton(onClick = onRemove) { Text(stringResource(R.string.action_remove)) }
        }
    }
}

@Composable
private fun VoiceCard(state: ComposerState, onToggle: () -> Unit, onDiscard: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.composer_voice_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.composer_voice_note), style = MaterialTheme.typography.bodySmall)
            Button(onClick = onToggle) {
                Text(
                    stringResource(
                        when {
                            state.recording -> R.string.action_stop
                            state.voiceDurationMs != null -> R.string.composer_voice_redo
                            else -> R.string.action_record
                        },
                    ),
                )
            }
            if (state.voiceDurationMs != null && !state.recording) {
                Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.composer_voice_ready, formatDuration(state.voiceDurationMs)))
                    TextButton(onClick = onDiscard) { Text(stringResource(R.string.action_remove)) }
                }
            }
        }
    }
}

internal fun mediaKindLabel(kind: MediaKind): Int = when (kind) {
    MediaKind.IMAGE -> R.string.media_image
    MediaKind.PDF -> R.string.media_pdf
    MediaKind.TEXT -> R.string.media_text
    MediaKind.AUDIO -> R.string.media_audio
}
