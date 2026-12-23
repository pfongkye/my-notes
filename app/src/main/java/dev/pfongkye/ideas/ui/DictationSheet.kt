package dev.pfongkye.ideas.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.voice.DictationFailure
import dev.pfongkye.ideas.pdf.voice.DictationState

/** The text of a failed dictation, in the language of the app. */
fun dictationFailureText(reason: DictationFailure): Int = when (reason) {
    DictationFailure.MIC_UNAVAILABLE -> R.string.pdf_dictation_err_mic
    DictationFailure.TOO_SHORT -> R.string.pdf_dictation_err_too_short
    DictationFailure.NOTHING_HEARD -> R.string.pdf_dictation_err_nothing
    DictationFailure.MODEL_MISSING -> R.string.pdf_dictation_err_model
    DictationFailure.CLOUD_BLOCKED -> R.string.pdf_dictation_err_blocked
    DictationFailure.MISSING_KEY -> R.string.pdf_dictation_err_key
    DictationFailure.PROVIDER -> R.string.pdf_dictation_err_provider
    DictationFailure.DEVICE_BUSY -> R.string.pdf_dictation_err_busy
    DictationFailure.FAILED -> R.string.pdf_dictation_err_failed
}

/** "0:07" for 7 seconds. */
fun dictationClock(ms: Long): String {
    val seconds = (ms / 1000).toInt()
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/**
 * The recording sheet: a big button that starts and stops (tap to start, tap to stop), the time, a level meter,
 * and Cancel. It shows idle, recording, transcribing and failure. It knows nothing about PDF pages, so the voice
 * form filling reuses it, with another [title] and [hint] for each statement.
 *
 * Leaving the app while recording cancels the recording: the microphone is not kept in the background.
 */
@Composable
fun DictationSheet(
    state: DictationState,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    title: String = stringResource(R.string.pdf_dictation_title),
    hint: String = stringResource(R.string.pdf_dictation_idle),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (state is DictationState.Recording) onCancel() }
    Dialog(onDismissRequest = onCancel) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                when (state) {
                    is DictationState.Recording -> {
                        Text(
                            stringResource(R.string.pdf_dictation_timer, dictationClock(state.elapsedMs), dictationClock(state.limitMs)),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        val meter = stringResource(R.string.pdf_dictation_level)
                        LinearProgressIndicator(
                            progress = { state.level },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = meter },
                        )
                        RecordButton(recording = true, onClick = onStop)
                    }
                    DictationState.Transcribing -> {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.pdf_dictation_transcribing), textAlign = TextAlign.Center)
                    }
                    is DictationState.Failed -> {
                        Text(stringResource(dictationFailureText(state.reason)), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.error)
                        Button(onClick = onStart) { Text(stringResource(R.string.pdf_dictation_retry)) }
                    }
                    DictationState.Idle, is DictationState.Done -> {
                        Text(hint, textAlign = TextAlign.Center)
                        RecordButton(recording = false, onClick = onStart)
                    }
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(if (state is DictationState.Failed) R.string.action_close else R.string.action_cancel))
                }
            }
        }
    }
}

/** A 72 dp round button: a microphone to start, a square to stop. */
@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (recording) R.string.pdf_dictation_stop else R.string.pdf_dictation_start)
    val color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val onColor = if (recording) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary
    Box(
        Modifier.size(72.dp).clip(CircleShape).background(color)
            .clickable(onClick = onClick)
            .semantics { contentDescription = label; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (recording) PdfIcons.Stop else PdfIcons.Mic, null, Modifier.size(36.dp), tint = onColor)
    }
}
