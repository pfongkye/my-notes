package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.voice.ApplyReport
import dev.pfongkye.ideas.pdf.voice.DictationOnlyReason
import dev.pfongkye.ideas.pdf.voice.DictationState
import dev.pfongkye.ideas.pdf.voice.FillFailure
import dev.pfongkye.ideas.pdf.voice.FillPrompt
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.VoiceFillState

/** What the sheets of "Remplir en parlant" can ask for. Every default does nothing, so a screenshot test passes none. */
class VoiceFillActions(
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onCancelRecording: () -> Unit = {},
    val onAddStatement: () -> Unit = {},
    val onFill: () -> Unit = {},
    val onReview: (ReviewAction) -> Unit = {},
    val onApply: () -> Unit = {},
    val onApplyAll: () -> Unit = {},
    val onCancel: () -> Unit = {},
    val onAcceptDisclosure: () -> Unit = {},
    val onInstallModel: () -> Unit = {},
    val onChooseProvider: () -> Unit = {},
    val onDictate: () -> Unit = {},
    val onUndo: () -> Unit = {},
    val onSwapParents: () -> Unit = {},
    val onSpeakTheRest: () -> Unit = {},
)

/** The text of a failure, in the language of the app. */
fun fillFailureText(failure: FillFailure): Int = when (failure) {
    FillFailure.CLOUD_BLOCKED -> R.string.vf_err_blocked
    FillFailure.MISSING_KEY -> R.string.vf_err_key
    FillFailure.MODEL_MISSING -> R.string.vf_err_model
    FillFailure.PROVIDER -> R.string.vf_err_provider
    FillFailure.DEVICE_BUSY -> R.string.vf_err_busy
    FillFailure.TOO_LONG -> R.string.vf_err_too_long
    FillFailure.UNREADABLE -> R.string.vf_err_unreadable
    FillFailure.NOTHING_TO_FILL -> R.string.vf_err_nothing
    FillFailure.NO_PROFILE_MATCH -> R.string.vf_err_profile_nothing
    FillFailure.READ_FAILED -> R.string.vf_err_read
    FillFailure.APPLY_FAILED -> R.string.vf_err_apply
    FillFailure.FAILED -> R.string.vf_err_failed
}

/**
 * The sheet for the current [state] of the flow. Stateless: a screenshot test gives each state in turn. [dictation] is the
 * state of the microphone, used while the flow is listening. [providerName] gives the name of a provider.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceFillHost(
    state: VoiceFillState,
    dictation: DictationState,
    actions: VoiceFillActions,
    providerName: @Composable (dev.pfongkye.ideas.ai.Provider) -> String = { stringResource(providerLabel(it)) },
) {
    when (state) {
        VoiceFillState.Idle -> Unit
        is VoiceFillState.Choose -> {
            val body = when (val p = state.prompt) {
                FillPrompt.NeedsChoice -> stringResource(R.string.vf_choose_needs_choice)
                FillPrompt.ModelMissing -> stringResource(R.string.vf_choose_model_missing)
                FillPrompt.PrivacyBlocked -> stringResource(R.string.vf_choose_blocked)
                is FillPrompt.MissingKey -> stringResource(R.string.vf_choose_key, providerName(p.provider))
            }
            FillDialog(stringResource(R.string.vf_choose_title), actions.onCancel, body = { Text(body) }) {
                TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_close)) }
                if (state.prompt !is FillPrompt.PrivacyBlocked) {
                    OutlinedButton(onClick = actions.onChooseProvider) { Text(stringResource(R.string.vf_choose_provider)) }
                }
                if (state.prompt == FillPrompt.NeedsChoice || state.prompt == FillPrompt.ModelMissing) {
                    Button(onClick = actions.onInstallModel) { Text(stringResource(R.string.vf_choose_install)) }
                }
            }
        }
        is VoiceFillState.Disclosure -> {
            val name = providerName(state.provider)
            FillDialog(stringResource(R.string.vf_disclosure_title, name), actions.onCancel, body = { Text(stringResource(R.string.vf_disclosure_body, name)) }) {
                TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) }
                Button(onClick = actions.onAcceptDisclosure) { Text(stringResource(R.string.vf_disclosure_continue)) }
            }
        }
        VoiceFillState.Preparing -> FillDialog(stringResource(R.string.vf_entry), actions.onCancel, body = { Progress(stringResource(R.string.vf_preparing)) }) {
            TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
        is VoiceFillState.DictationOnly -> {
            val scanned = state.reason == DictationOnlyReason.SCANNED
            FillDialog(
                stringResource(R.string.vf_scanned_title), actions.onCancel,
                body = { Text(stringResource(if (scanned) R.string.vf_scanned_body else R.string.vf_no_fields_body)) },
            ) {
                TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_close)) }
                Button(onClick = actions.onDictate) { Text(stringResource(R.string.vf_entry_dictate)) }
            }
        }
        is VoiceFillState.Listening -> DictationSheet(
            state = dictation,
            onStart = actions.onStart,
            onStop = actions.onStop,
            onCancel = actions.onCancelRecording,
            title = stringResource(if (state.statements.isEmpty()) R.string.vf_listen_title else R.string.vf_listen_title_next),
            hint = stringResource(R.string.vf_listen_hint),
        )
        is VoiceFillState.Heard -> FillDialog(
            stringResource(R.string.vf_heard_title), actions.onCancel,
            body = { state.statements.forEach { Text("“$it”") } },
        ) {
            TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) }
            OutlinedButton(onClick = actions.onAddStatement) { Text(stringResource(R.string.vf_heard_add)) }
            Button(onClick = actions.onFill) { Text(stringResource(R.string.vf_heard_fill)) }
        }
        is VoiceFillState.Filling -> FillDialog(
            stringResource(R.string.vf_entry), actions.onCancel,
            body = {
                Text(stringResource(R.string.vf_filling, state.done, state.total))
                LinearProgressIndicator(progress = { if (state.total == 0) 0f else state.done / state.total.toFloat() }, modifier = Modifier.fillMaxWidth())
            },
        ) {
            TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
        is VoiceFillState.Review -> VoiceFillReviewSheet(
            state.review, actions.onReview, actions.onApply, actions.onApplyAll, actions.onCancel, state.profile,
            onSwapParents = actions.onSwapParents, onSpeakTheRest = actions.onSpeakTheRest,
        )
        VoiceFillState.Applying -> FillDialog(stringResource(R.string.vf_entry), onDismiss = {}, body = { Progress(stringResource(R.string.vf_applying)) }) {}
        is VoiceFillState.Done -> FillDialog(stringResource(R.string.vf_done_title), actions.onCancel, body = { ResultBody(state.report) }) {
            if (state.report.overlayItems > 0) OutlinedButton(onClick = actions.onUndo) { Text(stringResource(R.string.vf_done_undo)) }
            Button(onClick = actions.onCancel) { Text(stringResource(R.string.action_close)) }
        }
        is VoiceFillState.Failed -> FillDialog(
            stringResource(R.string.vf_entry), actions.onCancel,
            body = { Text(stringResource(fillFailureText(state.failure)), color = MaterialTheme.colorScheme.error) },
        ) {
            TextButton(onClick = actions.onCancel) { Text(stringResource(R.string.action_close)) }
            if (state.retry) {
                if (state.failure == FillFailure.NOTHING_TO_FILL) {
                    Button(onClick = actions.onAddStatement) { Text(stringResource(R.string.vf_heard_add)) }
                } else {
                    Button(onClick = actions.onFill) { Text(stringResource(R.string.action_retry)) }
                }
            }
        }
    }
}

@Composable
private fun Progress(text: String) {
    CircularProgressIndicator()
    Text(text)
}

@Composable
private fun ResultBody(report: ApplyReport) {
    Text(pluralStringResource(R.plurals.vf_done_applied, report.applied, report.applied), style = MaterialTheme.typography.bodyLarge)
    report.ticksSkipped.forEach { Text(stringResource(R.string.vf_done_tick_skipped, it), color = MaterialTheme.colorScheme.error) }
    report.notPlaced.forEach { Text(stringResource(R.string.vf_done_not_placed, it.label, it.value), color = MaterialTheme.colorScheme.error) }
    if (report.refused > 0) Text(pluralStringResource(R.plurals.vf_done_refused, report.refused, report.refused), color = MaterialTheme.colorScheme.error)
    if (report.tight > 0) Text(pluralStringResource(R.plurals.vf_done_tight, report.tight, report.tight))
    if (report.overlayItems > 0) Text(stringResource(R.string.vf_done_move_hint), style = MaterialTheme.typography.bodySmall)
    if (report.fieldEdits > 0) Text(stringResource(R.string.vf_done_fields_hint), style = MaterialTheme.typography.bodySmall)
}

/** A dialog that wraps its text, scrolls when it is taller than the window (font scale 1.3, landscape) and keeps its buttons in view. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FillDialog(title: String, onDismiss: () -> Unit, body: @Composable () -> Unit, buttons: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(dismissOnClickOutside = false)) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.Start,
                ) { body() }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) { buttons() }
            }
        }
    }
}
