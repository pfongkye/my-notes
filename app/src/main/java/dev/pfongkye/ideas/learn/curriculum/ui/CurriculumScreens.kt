package dev.pfongkye.ideas.learn.curriculum.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.curriculum.EditError
import dev.pfongkye.ideas.learn.settings.LearnBlock

@Composable
fun CurriculumMessage.text(): String = when (this) {
    is CurriculumMessage.Imported -> stringResource(R.string.learn_curr_import_done, name)
    CurriculumMessage.ParentOnly -> stringResource(R.string.learn_curr_parent_only)
    is CurriculumMessage.Approved -> stringResource(R.string.learn_curr_approved, count)
    CurriculumMessage.EmptyDocument -> stringResource(R.string.learn_curr_err_empty)
    CurriculumMessage.InvalidTwice -> stringResource(R.string.learn_curr_err_invalid)
    is CurriculumMessage.ModelFailed -> stringResource(R.string.learn_curr_err_model, detail)
    is CurriculumMessage.FirstUse -> stringResource(R.string.learn_curr_err_first_use, provider)
    CurriculumMessage.Truncated -> stringResource(R.string.learn_curr_err_truncated)
    is CurriculumMessage.Blocked -> stringResource(
        when (reason) {
            LearnBlock.NO_PROFILE -> R.string.learn_curr_block_no_profile
            LearnBlock.STEP_OFF -> R.string.learn_curr_block_step_off
            LearnBlock.GLOBAL_SWITCH -> R.string.learn_curr_block_global
            LearnBlock.MODULE_ON_DEVICE_ONLY -> R.string.learn_curr_block_device
            LearnBlock.NEEDS_CONFIRMATION -> R.string.learn_curr_block_confirm
            LearnBlock.MISSING_KEY -> R.string.learn_curr_block_key
            LearnBlock.MISSING_MODEL -> R.string.learn_curr_block_model
        },
    )
    is CurriculumMessage.Refused -> stringResource(
        when (error) {
            EditError.BLANK_TITLE -> R.string.learn_curr_edit_err_blank
            EditError.UNKNOWN_SKILL -> R.string.learn_curr_edit_err_unknown
            EditError.UNKNOWN_SUBJECT -> R.string.learn_curr_edit_err_subject
            EditError.UNKNOWN_LEVEL -> R.string.learn_curr_edit_err_level
            EditError.CYCLE -> R.string.learn_curr_edit_err_cycle
            EditError.SELF_LINK -> R.string.learn_curr_edit_err_self
            EditError.ALREADY_LINKED -> R.string.learn_curr_edit_err_linked
            EditError.OTHER_SUBJECT -> R.string.learn_curr_edit_err_other_subject
            EditError.LEVEL_RANGE -> R.string.learn_curr_edit_err_range
            EditError.NO_SUBJECT -> R.string.learn_curr_edit_err_no_subject
        },
    )
}

@Composable
private fun difficultyLabel(d: Difficulty) = stringResource(
    when (d) {
        Difficulty.RECOGNITION -> R.string.learn_curr_diff_recognition
        Difficulty.RECALL -> R.string.learn_curr_diff_recall
        Difficulty.APPLY -> R.string.learn_curr_diff_apply
        Difficulty.TRANSFER -> R.string.learn_curr_diff_transfer
    },
)

/** The label that marks the bundled example. Shown wherever the example is listed or chosen. */
@Composable
fun IndicativeLabel() {
    AssistChip(onClick = {}, label = { Text(stringResource(R.string.learn_curr_indicative)) })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurriculumHomeScreen(state: CurriculumUiState, actions: CurriculumActions) {
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_curr_title, state.profileName)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.learn_curr_back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.learn_curr_intro), style = MaterialTheme.typography.bodyMedium)
            state.message?.let { MessageCard(it.text(), error = it is CurriculumMessage.ParentOnly) }
            state.approvedCount?.let { MessageCard(stringResource(R.string.learn_curr_approved, it)) }
            if (state.importErrors.isNotEmpty()) ImportErrorCard(state.importErrors)
            if (state.approvedCount == null) {
                Text(stringResource(R.string.learn_curr_none), style = MaterialTheme.typography.titleSmall)
            }
            ChoiceButton(R.string.learn_curr_import, R.string.learn_curr_import_hint, actions.onImport)
            ChoiceButton(R.string.learn_curr_propose, R.string.learn_curr_propose_hint, actions.onOpenPropose)
            ChoiceButton(R.string.learn_curr_empty, R.string.learn_curr_empty_hint, actions.onStartEmpty)
            val examples = state.packs.filter { it.indicative }
            if (examples.isNotEmpty()) {
                ChoiceButton(R.string.learn_curr_copy, R.string.learn_curr_copy_hint) {
                    if (examples.size == 1) actions.onCopyExample(examples.first().id) else picking = true
                }
            }
            Text(stringResource(R.string.learn_curr_packs), style = MaterialTheme.typography.titleSmall)
            state.packs.forEach { row ->
                PackCard(row, onDelete = { deleting = row.id })
            }
        }
    }
    deleting?.let { id ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.learn_curr_delete_pack_title)) },
            text = { Text(stringResource(R.string.learn_curr_delete_pack_body, "$id.json")) },
            confirmButton = { TextButton(onClick = { actions.onDeletePack(id); deleting = null }) { Text(stringResource(R.string.learn_curr_delete_pack)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.learn_curr_cancel)) } },
        )
    }
    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(stringResource(R.string.learn_curr_copy_pick_title)) },
            text = {
                Column {
                    state.packs.filter { it.indicative }.forEach { row ->
                        TextButton(onClick = { picking = false; actions.onCopyExample(row.id) }) { Text(row.name) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.learn_curr_cancel)) } },
        )
    }
}

@Composable
private fun ChoiceButton(title: Int, hint: Int, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth()) {
            Text(stringResource(title), fontWeight = FontWeight.SemiBold)
            Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun MessageCard(text: String, error: Boolean = false) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) { Text(text, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun ImportErrorCard(errors: List<String>) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.learn_curr_import_error_title), fontWeight = FontWeight.SemiBold)
            errors.take(MAX_SHOWN_ERRORS).forEach { Text("- $it", style = MaterialTheme.typography.bodySmall) }
            if (errors.size > MAX_SHOWN_ERRORS) Text("... +${errors.size - MAX_SHOWN_ERRORS}", style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.learn_curr_import_error_none), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private const val MAX_SHOWN_ERRORS = 8

@Composable
private fun PackCard(row: CurriculumPackRow, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.name, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.learn_curr_pack_line, row.id, row.skillCount), style = MaterialTheme.typography.bodySmall)
            if (row.indicative) {
                IndicativeLabel()
                Text(stringResource(R.string.learn_curr_indicative_note), style = MaterialTheme.typography.bodySmall)
            }
            if (row.user) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.learn_curr_user_pack), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.learn_curr_delete_pack)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CurriculumProposeScreen(state: CurriculumUiState, actions: CurriculumActions) {
    var subject by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable(state.defaultLevel) { mutableStateOf(state.defaultLevel) }
    var language by rememberSaveable(state.defaultLanguage) { mutableStateOf(state.defaultLanguage) }
    var strict by rememberSaveable { mutableStateOf(true) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_curr_propose_title)) },
                navigationIcon = { TextButton(onClick = actions.onCloseProposal) { Text(stringResource(R.string.learn_curr_back)) } },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            state.message?.let { MessageCard(it.text(), error = it !is CurriculumMessage.Truncated) }
            OutlinedTextField(subject, { subject = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.learn_curr_propose_subject)) }, singleLine = true)
            OutlinedTextField(level, { level = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.learn_curr_propose_level)) }, singleLine = true)
            Text(stringResource(R.string.learn_curr_propose_language), style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(language == "en", { language = "en" }, label = { Text("English") })
                FilterChip(language == "fr", { language = "fr" }, label = { Text("Français") })
            }
            OutlinedTextField(
                state.proposalText, actions.onProposalText, Modifier.fillMaxWidth().height(160.dp),
                label = { Text(stringResource(R.string.learn_curr_propose_text)) },
                placeholder = { Text(stringResource(R.string.learn_curr_propose_text_hint)) },
            )
            Text(stringResource(R.string.learn_curr_propose_sources), style = MaterialTheme.typography.labelMedium)
            if (state.sources.isEmpty()) {
                Text(stringResource(R.string.learn_curr_propose_no_sources), style = MaterialTheme.typography.bodySmall)
            } else {
                state.sources.forEach { TextButton(onClick = { actions.onUseSource(it.id) }) { Text(it.title) } }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.learn_curr_propose_strict), fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.learn_curr_propose_strict_hint), style = MaterialTheme.typography.bodySmall)
                }
                Switch(strict, { strict = it })
            }
            Text(stringResource(R.string.learn_curr_propose_cloud_note), style = MaterialTheme.typography.bodySmall)
            Button(
                onClick = { actions.onPropose(subject, level, language, state.proposalText, strict) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(if (state.busy) R.string.learn_curr_propose_busy else R.string.learn_curr_propose_run)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CurriculumReviewScreen(state: CurriculumUiState, actions: CurriculumActions) {
    val review = state.review ?: return
    val r = actions.review
    var text by remember { mutableStateOf<TextDialog?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(review.title) },
                navigationIcon = { TextButton(onClick = r.onClose) { Text(stringResource(R.string.learn_curr_back)) } },
                actions = {
                    TextButton(onClick = r.onUndo, enabled = review.canUndo) { Text(stringResource(R.string.learn_curr_undo)) }
                    TextButton(onClick = r.onRedo, enabled = review.canRedo) { Text(stringResource(R.string.learn_curr_redo)) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.learn_curr_review_intro), style = MaterialTheme.typography.bodyMedium)
            state.message?.let { MessageCard(it.text(), error = it !is CurriculumMessage.Truncated) }
            ProblemsCard(review.problems)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = r.onApprove, enabled = review.problems.isEmpty() && review.nodes.isNotEmpty()) {
                    Text(stringResource(R.string.learn_curr_approve))
                }
                OutlinedButton(onClick = r.onAcceptAll) { Text(stringResource(R.string.learn_curr_accept_all)) }
                OutlinedButton(onClick = r.onExport) { Text(stringResource(R.string.learn_curr_export)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { text = TextDialog.Subject }) { Text(stringResource(R.string.learn_curr_node_add_subject)) }
                OutlinedButton(onClick = { text = TextDialog.Root }, enabled = review.hasSubjects) {
                    Text(stringResource(R.string.learn_curr_node_add_root))
                }
            }
            Text(stringResource(R.string.learn_curr_skill_count, review.nodes.size), style = MaterialTheme.typography.labelMedium)
            review.nodes.filter { it.visible }.forEach { node ->
                val selected = review.selected?.takeIf { it.id == node.id }
                NodeRow(node, selected = selected != null, onClick = { r.onSelect(if (selected != null) null else node.id) })
                if (selected != null) NodeEditor(selected, r, onText = { text = it })
            }
        }
    }
    text?.let { d ->
        TextInputDialog(
            title = stringResource(
                when (d) {
                    TextDialog.Subject -> R.string.learn_curr_dialog_title_subject
                    is TextDialog.Rename -> R.string.learn_curr_dialog_title_rename
                    else -> R.string.learn_curr_dialog_title_skill
                },
            ),
            initial = (d as? TextDialog.Rename)?.current.orEmpty(),
            onDismiss = { text = null },
            onConfirm = { value ->
                when (d) {
                    TextDialog.Subject -> r.onAddSubject(value)
                    TextDialog.Root -> r.onAddChild(null, value)
                    is TextDialog.Child -> r.onAddChild(d.parentId, value)
                    is TextDialog.Rename -> r.onRename(d.id, value)
                }
                text = null
            },
        )
    }
}

sealed interface TextDialog {
    data object Subject : TextDialog
    data object Root : TextDialog
    data class Child(val parentId: String) : TextDialog
    data class Rename(val id: String, val current: String) : TextDialog
}

@Composable
private fun ProblemsCard(problems: List<String>) {
    if (problems.isEmpty()) {
        Text(stringResource(R.string.learn_curr_no_problems), style = MaterialTheme.typography.bodySmall)
        return
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.learn_curr_problems), fontWeight = FontWeight.SemiBold)
            problems.take(MAX_SHOWN_ERRORS).forEach { Text("- $it", style = MaterialTheme.typography.bodySmall) }
            if (problems.size > MAX_SHOWN_ERRORS) Text("... +${problems.size - MAX_SHOWN_ERRORS}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun NodeRow(node: ReviewNode, selected: Boolean, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(start = (node.depth * 16).dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(node.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                Text(
                    node.levelLabel + if (node.prerequisiteCount > 0) " · ${node.prerequisiteCount}" else "",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (!node.accepted) Text(stringResource(R.string.learn_curr_rejected), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NodeEditor(n: SelectedNode, r: CurriculumReviewActions, onText: (TextDialog) -> Unit) {
    Card(Modifier.fillMaxWidth(), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onText(TextDialog.Rename(n.id, n.title)) }) { Text(stringResource(R.string.learn_curr_node_rename)) }
                OutlinedButton(onClick = { onText(TextDialog.Child(n.id)) }) { Text(stringResource(R.string.learn_curr_node_add_child)) }
                OutlinedButton(onClick = { r.onSetAccepted(n.id, !n.accepted) }) {
                    Text(stringResource(if (n.accepted) R.string.learn_curr_node_reject else R.string.learn_curr_node_accept))
                }
                OutlinedButton(onClick = { r.onDelete(n.id) }) { Text(stringResource(R.string.learn_curr_node_delete)) }
            }
            Text(stringResource(R.string.learn_curr_node_move), style = MaterialTheme.typography.labelMedium)
            ChoiceMenu(
                current = n.parentTitle ?: stringResource(R.string.learn_curr_node_top),
                choices = listOf<Pair<String?, String>>(null to stringResource(R.string.learn_curr_node_top)) + n.parentChoices,
                onPick = { r.onMove(n.id, it) },
            )
            Text(stringResource(R.string.learn_curr_node_prereqs), style = MaterialTheme.typography.labelMedium)
            if (n.prerequisites.isEmpty()) Text(stringResource(R.string.learn_curr_node_prereq_none), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                n.prerequisites.forEach { (id, title) ->
                    val desc = stringResource(R.string.learn_curr_node_remove_prereq, title)
                    AssistChip(onClick = { r.onRemovePrerequisite(n.id, id) }, label = { Text("$title  x") }, modifier = Modifier.semantics { contentDescription = desc })
                }
            }
            ChoiceMenu(
                current = stringResource(R.string.learn_curr_node_prereq_add),
                choices = n.prerequisiteChoices.map { (id, title) -> id as String? to title },
                onPick = { id -> if (id != null) r.onAddPrerequisite(n.id, id) },
            )
            Text(stringResource(R.string.learn_curr_node_level), style = MaterialTheme.typography.labelMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                ChoiceMenu(
                    current = n.levels.firstOrNull { it.first == n.levelFromId }?.second.orEmpty(),
                    choices = n.levels.map { (id, label) -> id as String? to label },
                    onPick = { id -> if (id != null) r.onSetLevel(n.id, id, if (n.levelToId == n.levelFromId) id else n.levelToId) },
                )
                Spacer(Modifier.width(8.dp))
                ChoiceMenu(
                    current = n.levels.firstOrNull { it.first == n.levelToId }?.second.orEmpty(),
                    choices = n.levels.map { (id, label) -> id as String? to label },
                    onPick = { id -> if (id != null) r.onSetLevel(n.id, n.levelFromId, id) },
                )
            }
            Text(stringResource(R.string.learn_curr_node_difficulty), style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Difficulty.entries.forEach { d ->
                    FilterChip(d in n.difficulties, { r.onToggleDifficulty(n.id, d) }, label = { Text(difficultyLabel(d)) })
                }
            }
        }
    }
}

@Composable
private fun ChoiceMenu(current: String, choices: List<Pair<String?, String>>, onPick: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        OutlinedButton(onClick = { open = true }) { Text(current) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (id, label) ->
                DropdownMenuItem(text = { Text(label) }, onClick = { open = false; onPick(id) })
            }
        }
    }
}

@Composable
private fun TextInputDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value, { value = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(value) }, enabled = value.isNotBlank()) { Text(stringResource(R.string.learn_curr_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.learn_curr_cancel)) } },
    )
}
