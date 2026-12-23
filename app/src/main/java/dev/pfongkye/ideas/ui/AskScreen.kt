package dev.pfongkye.ideas.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.platform.LocalContext
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.AskProblem
import dev.pfongkye.ideas.pdf.voice.DictationRunner

class AskActions(
    val onBack: () -> Unit,
    val onQuestion: (String) -> Unit,
    val onAsk: () -> Unit,
    val onStop: () -> Unit,
    val onConfirm: () -> Unit,
    val onCancelConfirm: () -> Unit,
    val onOpenCard: (String) -> Unit,
    val onOpenSettings: () -> Unit,
    val onOpenModels: () -> Unit,
    val onDictate: () -> Unit,
    val onDictationStart: () -> Unit,
    val onDictationStop: () -> Unit,
    val onDictationCancel: () -> Unit,
)

/** Ask my ideas: a question, one answer grounded in a few cards, and those cards as links. Nothing is kept as a conversation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskScreen(state: AskUiState, dictation: DictationRunner, dictationOpen: Boolean, actions: AskActions) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ask_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.ask_intro), style = MaterialTheme.typography.bodyMedium)
            OutlinedTextField(
                value = state.question,
                onValueChange = actions.onQuestion,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ask_question_label)) },
                minLines = 2,
                maxLines = 6,
                enabled = !state.busy,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { actions.onAsk() }),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                if (state.busy) {
                    OutlinedButton(onClick = actions.onStop, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ask_stop)) }
                } else {
                    Button(onClick = actions.onAsk, enabled = state.question.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.ask_submit))
                    }
                    OutlinedButton(onClick = actions.onDictate, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ask_dictate)) }
                }
            }
            when (state.phase) {
                AskPhase.RETRIEVING -> Progress(stringResource(R.string.ask_retrieving))
                AskPhase.GENERATING -> Progress(stringResource(R.string.ask_generating, state.consulted))
                AskPhase.STOPPED -> Text(stringResource(R.string.ask_stopped), style = MaterialTheme.typography.bodyMedium)
                AskPhase.REFUSED -> Card(modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ask_refusal), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
                }
                AskPhase.ANSWERED -> Answer(state, actions.onOpenCard)
                AskPhase.FAILED -> Failure(state.failure, actions)
                else -> Unit
            }
        }
    }
    val preview = state.preview
    if (state.phase == AskPhase.CONFIRM && preview != null) CloudPreview(preview, actions)
    if (dictationOpen) {
        val dictationState by dictation.state.collectAsState()
        DictationSheet(
            state = dictationState,
            onStart = actions.onDictationStart,
            onStop = actions.onDictationStop,
            onCancel = actions.onDictationCancel,
            title = stringResource(R.string.ask_dictation_title),
            hint = stringResource(R.string.ask_dictation_hint),
        )
    }
}

@Composable
private fun Progress(text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(text, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Answer(state: AskUiState, onOpenCard: (String) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.answer, style = MaterialTheme.typography.bodyLarge)
            if (!state.cited) Text(stringResource(R.string.ask_not_cited), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
    Text(
        stringResource(if (state.cited) R.string.ask_sources_title else R.string.ask_consulted_title),
        style = MaterialTheme.typography.titleSmall,
    )
    state.sources.forEachIndexed { index, source ->
        Card(modifier = Modifier.fillMaxWidth().clickable { onOpenCard(source.id) }) {
            Row(modifier = Modifier.padding(12.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.cited) Text("[${index + 1}]", style = MaterialTheme.typography.labelLarge)
                Text(
                    source.title.ifBlank { stringResource(R.string.library_card_untitled) },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun Failure(failure: AskFailure?, actions: AskActions) {
    val context = LocalContext.current
    val text = when (failure) {
        is AskFailure.Problem -> stringResource(
            when (failure.problem) {
                AskProblem.NEEDS_CHOICE -> R.string.ask_problem_needs_choice
                AskProblem.MODEL_MISSING -> R.string.ask_problem_model_missing
                AskProblem.BLOCKED_BY_PRIVACY -> R.string.ask_problem_privacy
                AskProblem.MISSING_KEY -> R.string.ask_problem_key
            },
        )
        is AskFailure.Ai -> storedErrorText(context, failure.error.toStoredError())
        else -> stringResource(R.string.ask_failed)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            val problem = (failure as? AskFailure.Problem)?.problem
            if (problem == AskProblem.NEEDS_CHOICE || problem == AskProblem.MODEL_MISSING) {
                OutlinedButton(onClick = actions.onOpenModels, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.ask_open_models)) }
            }
            if (problem != null || failure is AskFailure.Ai) {
                OutlinedButton(onClick = actions.onOpenSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.ask_open_providers)) }
            }
        }
    }
}

/** What the cloud step would receive, shown before the first use of a provider and model. Nothing was sent yet. */
@Composable
private fun CloudPreview(preview: AskPreview, actions: AskActions) {
    AlertDialog(
        onDismissRequest = actions.onCancelConfirm,
        title = { Text(stringResource(R.string.ask_preview_title)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.ask_preview_intro, stringResource(providerLabel(preview.provider)), preview.model), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.ask_preview_question), style = MaterialTheme.typography.labelLarge)
                Text(preview.question, style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.ask_preview_cards, preview.notes.size), style = MaterialTheme.typography.labelLarge)
                preview.notes.forEach { note ->
                    Text(note.title.ifBlank { stringResource(R.string.library_card_untitled) }, style = MaterialTheme.typography.titleSmall)
                    Text(note.text, style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.ask_preview_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { Button(onClick = actions.onConfirm) { Text(stringResource(R.string.ask_preview_send)) } },
        dismissButton = { TextButton(onClick = actions.onCancelConfirm) { Text(stringResource(R.string.ask_preview_cancel)) } },
    )
}
