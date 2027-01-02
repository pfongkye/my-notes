package dev.pfongkye.ideas.learn.ingest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.ui.LearnFirstUseDialog

/** Everything the "Add a source" screens can do, so the composables stay free of the controller. */
class IngestActions(
    val onBack: () -> Unit = {},
    val onPickFile: () -> Unit = {},
    val onCamera: () -> Unit = {},
    val onUrl: (String) -> Unit = {},
    val onText: (String) -> Unit = {},
    val onLicense: (LicenseId) -> Unit = {},
    val onGenerate: () -> Unit = {},
    val onAccept: (String) -> Unit = {},
    val onAcceptAll: () -> Unit = {},
    val onReject: (String) -> Unit = {},
    val onEdit: (String) -> Unit = {},
    val onSaveEdit: (String, String, String) -> Unit = { _, _, _ -> },
    val onCancelEdit: () -> Unit = {},
    val onConfirmFirstUse: () -> Unit = {},
    val onDismissFirstUse: () -> Unit = {},
)

/** The three screens of the flow and the first-use dialog. */
@Composable
fun IngestFlow(state: IngestUiState, actions: IngestActions) {
    when (state.stage) {
        IngestStage.ADD -> AddSourceScreen(state, actions)
        IngestStage.PREVIEW -> IngestPreviewScreen(state, actions)
        IngestStage.REVIEW -> IngestReviewScreen(state, actions)
    }
    state.firstUse?.let { LearnFirstUseDialog(it, onConfirm = actions.onConfirmFirstUse, onDismiss = actions.onDismissFirstUse) }
}

@Composable
private fun messageText(message: IngestMessage): String = stringResource(
    when (message) {
        IngestMessage.ParentNeeded -> R.string.learn_ingest_parent_needed
        is IngestMessage.Blocked -> when (message.reason) {
            IngestBlock.CHILD_URL -> R.string.learn_ingest_blocked_child_url
            IngestBlock.PRIVACY_URL -> R.string.learn_ingest_blocked_privacy_url
            IngestBlock.NO_PROFILE -> R.string.learn_ingest_blocked_no_profile
            IngestBlock.STEP_OFF -> R.string.learn_ingest_blocked_step_off
            IngestBlock.GLOBAL_SWITCH -> R.string.learn_ingest_blocked_global
            IngestBlock.MODULE_ON_DEVICE_ONLY -> R.string.learn_ingest_blocked_module
            IngestBlock.NEEDS_CONFIRMATION -> R.string.learn_ingest_blocked_confirmation
            IngestBlock.MISSING_KEY -> R.string.learn_ingest_blocked_key
            IngestBlock.MISSING_MODEL -> R.string.learn_ingest_blocked_model
        }
        is IngestMessage.Failed -> when (message.error) {
            IngestError.EMPTY_TEXT -> R.string.learn_ingest_error_empty
            IngestError.FILE_TOO_LARGE -> R.string.learn_ingest_error_too_large
            IngestError.READ_FAILED -> R.string.learn_ingest_error_read
            IngestError.NETWORK -> R.string.learn_ingest_error_network
            IngestError.URL_INVALID -> R.string.learn_ingest_error_url_invalid
            IngestError.URL_ROBOTS -> R.string.learn_ingest_error_url_robots
            IngestError.URL_REDIRECT -> R.string.learn_ingest_error_url_redirect
            IngestError.URL_HTTP -> R.string.learn_ingest_error_url_http
            IngestError.URL_TYPE -> R.string.learn_ingest_error_url_type
            IngestError.URL_TOO_LARGE -> R.string.learn_ingest_error_url_large
            IngestError.GENERATION_FAILED -> R.string.learn_ingest_error_generation
            IngestError.NOT_FOUND -> R.string.learn_ingest_error_not_found
        }
    },
)

@Composable
private fun MessageCard(message: IngestMessage) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(messageText(message), modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun Busy(busy: IngestBusy) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(modifier = Modifier.padding(4.dp))
        Text(
            stringResource(
                when (busy) {
                    IngestBusy.READING -> R.string.learn_ingest_reading
                    IngestBusy.SUMMARISING -> R.string.learn_ingest_summarising
                    IngestBusy.GENERATING -> R.string.learn_ingest_generating
                },
            ),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSourceScreen(state: IngestUiState, actions: IngestActions) {
    var url by rememberSaveable { mutableStateOf("") }
    var text by rememberSaveable { mutableStateOf("") }
    val idle = state.busy == null
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_ingest_add_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.learn_ingest_add_body), style = MaterialTheme.typography.bodyMedium)
            state.busy?.let { Busy(it) }
            state.message?.let { MessageCard(it) }
            Button(onClick = actions.onPickFile, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_ingest_pick_file))
            }
            OutlinedButton(onClick = actions.onCamera, enabled = idle, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_ingest_camera))
            }
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text(stringResource(R.string.learn_ingest_url_label)) },
                singleLine = true,
                enabled = !state.childProfile,
                supportingText = if (state.childProfile) ({ Text(stringResource(R.string.learn_ingest_blocked_child_url)) }) else null,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { actions.onUrl(url) },
                enabled = idle && !state.childProfile && url.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.learn_ingest_url_go)) }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.learn_ingest_paste_label)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = { actions.onText(text) }, enabled = idle && text.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_ingest_paste_go))
            }
        }
    }
}

@Composable
fun licenseLabel(id: LicenseId): String = if (id == LicenseId.UNKNOWN) stringResource(R.string.learn_ingest_licence_unknown) else id.label

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun IngestPreviewScreen(state: IngestUiState, actions: IngestActions) {
    val preview = state.preview
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_ingest_preview_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.source?.let { Text(it.title, style = MaterialTheme.typography.titleMedium) }
            preview?.let {
                Text(stringResource(R.string.learn_ingest_preview_stats, it.passageCount, it.characters), style = MaterialTheme.typography.bodySmall)
            }
            if (state.pagesTotal > 0) {
                Text(stringResource(R.string.learn_ingest_preview_pages, state.pagesRead, state.pagesTotal), style = MaterialTheme.typography.bodySmall)
            }
            if (state.textCut) Text(stringResource(R.string.learn_ingest_preview_cut), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.learn_ingest_preview_summary), style = MaterialTheme.typography.titleSmall)
            Text(
                preview?.summary ?: stringResource(R.string.learn_ingest_preview_summary_missing),
                style = MaterialTheme.typography.bodyMedium,
            )
            preview?.summaryBlocked?.let { MessageCard(IngestMessage.Blocked(it)) }
            Text(stringResource(R.string.learn_ingest_preview_headings), style = MaterialTheme.typography.titleSmall)
            if (preview == null || preview.outline.isEmpty()) {
                Text(stringResource(R.string.learn_ingest_preview_no_headings), style = MaterialTheme.typography.bodySmall)
            } else {
                preview.outline.forEach {
                    Text("• ${it.title}", modifier = Modifier.padding(start = ((it.level - 1) * 16).dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            state.source?.let { LicenseSection(it, state.proposal, actions) }
            state.busy?.let { Busy(it) }
            state.message?.let { MessageCard(it) }
            Button(onClick = actions.onGenerate, enabled = state.busy == null, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_ingest_generate))
            }
            if (state.source?.status == SourceStatus.ERROR) {
                OutlinedButton(onClick = actions.onGenerate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_retry)) }
            }
        }
    }
}

/** The licence of the source: what is set, what the detector proposes, and the button that confirms it (R40.3). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LicenseSection(source: Source, proposal: LicenseProposal?, actions: IngestActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.learn_ingest_licence_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.learn_ingest_licence_current, licenseLabel(source.license.id)), style = MaterialTheme.typography.bodyMedium)
            if (proposal != null && proposal.license != LicenseId.UNKNOWN && proposal.license != source.license.id) {
                val label = licenseLabel(proposal.license)
                Text(
                    stringResource(if (proposal.fromPage) R.string.learn_ingest_licence_proposal_page else R.string.learn_ingest_licence_proposal_host, label),
                    style = MaterialTheme.typography.bodySmall,
                )
                Button(onClick = { actions.onLicense(proposal.license) }) { Text(stringResource(R.string.learn_ingest_licence_use, label)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (source.license.nonCommercial) AssistChip(onClick = {}, label = { Text(stringResource(R.string.learn_ingest_licence_flags_nc)) })
                if (source.license.shareAlike) AssistChip(onClick = {}, label = { Text(stringResource(R.string.learn_ingest_licence_flags_sa)) })
            }
            if (source.license.isUnknown) {
                Text(stringResource(R.string.learn_ingest_licence_unknown_hint), style = MaterialTheme.typography.bodySmall)
            }
            Text(source.license.attribution, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun typeLabel(type: DraftType) = stringResource(
    when (type) {
        DraftType.CLOZE -> R.string.learn_ingest_type_cloze
        DraftType.SHORT_ANSWER -> R.string.learn_ingest_type_short_answer
        DraftType.MULTIPLE_CHOICE -> R.string.learn_ingest_type_multiple_choice
        DraftType.SCENARIO -> R.string.learn_ingest_type_scenario
    },
)

@Composable
private fun levelLabel(level: Difficulty) = stringResource(
    when (level) {
        Difficulty.RECOGNITION -> R.string.learn_ingest_level_recognition
        Difficulty.RECALL -> R.string.learn_ingest_level_recall
        Difficulty.APPLY -> R.string.learn_ingest_level_apply
        Difficulty.TRANSFER -> R.string.learn_ingest_level_transfer
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IngestReviewScreen(state: IngestUiState, actions: IngestActions) {
    val pending = state.drafts.filter { it.status == DraftStatus.PENDING }
    val stats = state.source?.stats
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_ingest_review_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.learn_ingest_review_pending, pending.size), style = MaterialTheme.typography.titleSmall)
                    if (stats != null && stats.dropped > 0) {
                        Text(
                            stringResource(R.string.learn_ingest_review_dropped, stats.dropped, stats.droppedNoCitation, stats.droppedDuplicate, stats.droppedInvalid),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    state.message?.let { MessageCard(it) }
                    if (pending.isNotEmpty()) {
                        Button(onClick = actions.onAcceptAll, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_ingest_accept_all)) }
                    } else {
                        Text(stringResource(R.string.learn_ingest_review_empty), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            items(pending, key = { it.id }) { card ->
                DraftCardItem(card, state.source, editing = state.editing == card.id, actions = actions)
            }
            item { Box(Modifier.padding(8.dp)) }
        }
    }
}

/** One pending card with its citation and the source line (licence and attribution), and accept, edit, reject. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DraftCardItem(card: DraftCard, source: Source?, editing: Boolean, actions: IngestActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${typeLabel(card.type)} · ${levelLabel(card.level)}", style = MaterialTheme.typography.labelMedium)
            if (editing) {
                var prompt by rememberSaveable(card.id) { mutableStateOf(card.prompt) }
                var answer by rememberSaveable(card.id) { mutableStateOf(card.answer) }
                OutlinedTextField(prompt, { prompt = it }, label = { Text(stringResource(R.string.learn_ingest_edit_prompt)) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(answer, { answer = it }, label = { Text(stringResource(R.string.learn_ingest_edit_answer)) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { actions.onSaveEdit(card.id, prompt, answer) }) { Text(stringResource(R.string.action_save)) }
                    TextButton(onClick = actions.onCancelEdit) { Text(stringResource(R.string.action_cancel)) }
                }
            } else {
                Text(card.prompt, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.learn_ingest_answer, card.answer), style = MaterialTheme.typography.bodyMedium)
                if (card.choices.size > 1) {
                    Text(stringResource(R.string.learn_ingest_choices, card.choices.joinToString(" / ")), style = MaterialTheme.typography.bodySmall)
                }
                Text(
                    stringResource(R.string.learn_ingest_citation, card.citation.passageId.uppercase(), card.citation.quote),
                    style = MaterialTheme.typography.bodySmall,
                )
                source?.let {
                    Text(
                        stringResource(R.string.learn_ingest_source_line, it.title, licenseLabel(it.license.id)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(it.license.attribution, style = MaterialTheme.typography.bodySmall)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { actions.onAccept(card.id) }) { Text(stringResource(R.string.learn_ingest_accept)) }
                    OutlinedButton(onClick = { actions.onEdit(card.id) }) { Text(stringResource(R.string.learn_ingest_edit)) }
                    OutlinedButton(onClick = { actions.onReject(card.id) }) { Text(stringResource(R.string.learn_ingest_reject)) }
                }
            }
        }
    }
}
