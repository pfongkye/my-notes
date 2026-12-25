package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.tasks.CalendarEventSpec
import dev.pfongkye.ideas.tasks.CalendarIntents
import kotlinx.coroutines.launch
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.LinkAction
import dev.pfongkye.ideas.data.MergePlan
import dev.pfongkye.ideas.data.MergeSnapshot
import dev.pfongkye.ideas.data.RelatedState

/** Which text of the card is shown. R4.2: the raw transcript stays one tap away. */
enum class CardView { STRUCTURED, RAW }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardDetailScreen(
    card: CardDetail?,
    transcript: String?,
    source: CardSource?,
    playingId: String?,
    onBack: () -> Unit,
    onSetStatus: (CardStatus) -> Unit,
    onSave: (CardEditForm, onDone: () -> Unit) -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    initialView: CardView = CardView.STRUCTURED,
    initialEditing: Boolean = false,
    extras: CardExtras = CardExtras(),
    onEditDrawing: (mediaId: String) -> Unit = {},
    onReread: () -> Unit = {},
    related: RelatedState = RelatedState(emptyList(), emptyList()),
    captures: List<SourceCapture> = emptyList(),
    mergePreview: MergePlan? = null,
    undoableMerge: MergeSnapshot? = null,
    message: Int? = null,
    onOpenCard: (String) -> Unit = {},
    onLink: (String, LinkAction) -> Unit = { _, _ -> },
    onRequestMerge: (String) -> Unit = {},
    onConfirmMerge: () -> Unit = {},
    onCancelMerge: () -> Unit = {},
    onUndoMerge: () -> Unit = {},
    onMergeWindowEnded: (MergeSnapshot) -> Unit = {},
    onSplit: (String) -> Unit = {},
    onMessageShown: () -> Unit = {},
    onSetKind: (CardKind) -> Unit = {},
    checklist: ChecklistActions = ChecklistActions(),
    onSetEvent: (start: Long?, end: Long?, allDay: Boolean) -> Unit = { _, _, _ -> },
    nowMillis: Long = System.currentTimeMillis(),
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
) {
    val snackbars = remember { SnackbarHostState() }
    // The undo window: the standard Long snackbar, about 10 seconds. When it ends the merge is final.
    val mergedMessage = stringResource(R.string.merge_done)
    val undoLabel = stringResource(R.string.merge_undo)
    LaunchedEffect(undoableMerge) {
        val snapshot = undoableMerge ?: return@LaunchedEffect
        val result = snackbars.showSnackbar(mergedMessage, actionLabel = undoLabel, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) onUndoMerge() else onMergeWindowEnded(snapshot)
    }
    val shown = message?.let { stringResource(it) }
    LaunchedEffect(shown) {
        if (shown != null) {
            snackbars.showSnackbar(shown, duration = SnackbarDuration.Short)
            onMessageShown()
        }
    }
    // The calendar app saves the event, so nothing is stored here. With no calendar app a snackbar says so.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noCalendar = stringResource(R.string.calendar_none)
    val openCalendar = { spec: CalendarEventSpec ->
        if (!CalendarIntents.start(context, spec)) scope.launch { snackbars.showSnackbar(noCalendar, duration = SnackbarDuration.Short) }
        Unit
    }
    var view by rememberSaveable { mutableStateOf(initialView) }
    var editing by rememberSaveable { mutableStateOf(initialEditing) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbars) },
        topBar = {
            TopAppBar(
                // The structured view and the edit form already show the full title, so the bar
                // repeats it only in the raw view, on one line with an ellipsis.
                title = {
                    if (card != null && view == CardView.RAW) {
                        Text(
                            card.card.title.ifBlank { stringResource(R.string.library_card_untitled) },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } },
                actions = {
                    if (card != null && !editing && view == CardView.STRUCTURED) {
                        TextButton(onClick = { editing = true }) { Text(stringResource(R.string.action_edit)) }
                    }
                },
            )
        },
    ) { padding ->
        if (card == null) {
            Text(
                stringResource(R.string.card_not_found),
                modifier = Modifier.padding(padding).padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
            return@Scaffold
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StatusSelector(card.card.status, onSetStatus)
            KindSection(card.card.kind, onSetKind)
            RelatedBadge(related.count)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                CardView.entries.forEachIndexed { index, option ->
                    SegmentedButton(
                        selected = view == option,
                        onClick = {
                            view = option
                            if (option == CardView.RAW) editing = false
                        },
                        shape = SegmentedButtonDefaults.itemShape(index, CardView.entries.size),
                    ) {
                        Text(
                            stringResource(
                                if (option == CardView.STRUCTURED) R.string.card_view_structured else R.string.card_view_raw,
                            ),
                        )
                    }
                }
            }
            when {
                view == CardView.RAW -> RawView(transcript, extras.ocr, extras.diagramFailed)
                editing -> EditForm(
                    initial = card.toForm(),
                    onCancel = { editing = false },
                    onSave = { form -> onSave(form) { editing = false } },
                )
                else -> StructuredView(card, shownDiagrams = extras.diagrams)
            }
            if (view == CardView.STRUCTURED && !editing) DiagramSection(extras.diagrams)
            if (view == CardView.STRUCTURED && !editing) {
                val reminderPermission = rememberReminderPermission()
                val checklistWithPermission = remember(checklist, reminderPermission) {
                    ChecklistActions(
                        checklist.onAdd, checklist.onEditText, checklist.onToggle, checklist.onDelete, checklist.onMove,
                        onSetDue = { id, dueAt, hasTime ->
                            checklist.onSetDue(id, dueAt, hasTime)
                            if (dueAt != null) reminderPermission.onDueSet()
                        },
                    )
                }
                ChecklistSection(
                    card.tasks, card.card.kind, card.card.status, checklistWithPermission, nowMillis, zone,
                    notificationsAllowed = reminderPermission.allowed,
                    onOpenNotificationSettings = reminderPermission.openSettings,
                    onAddToCalendar = { task -> CalendarIntents.forTask(card.card, task, zone)?.let { openCalendar(it) } },
                )
                EventSection(
                    card.card.eventStartAt, card.card.eventEndAt, card.card.eventAllDay, onSetEvent, zone,
                    onAddToCalendar = CalendarIntents.forCard(card.card, zone)?.let { spec -> { openCalendar(spec) } },
                )
            }
            if (view == CardView.STRUCTURED && !editing) {
                RelatedSection(related, onOpenCard, onLink, onRequestMerge)
                SourcesSection(captures, onSplit)
            }
            SourceSection(source, playingId, onPlay)
            SourceImages(source, onEditDrawing, onReread)
            OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_delete))
            }
        }
    }

    if (mergePreview != null) MergeDialog(mergePreview, onConfirmMerge, onCancelMerge)

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.card_delete_title)) },
            text = { Text(stringResource(R.string.card_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatusSelector(selected: CardStatus, onSelect: (CardStatus) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.card_field_status), style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.selectableGroup()) {
            CardStatus.entries.forEach { status ->
                FilterChip(
                    selected = status == selected,
                    onClick = { onSelect(status) },
                    label = { Text(stringResource(cardStatusLabel(status))) },
                )
            }
        }
    }
}

@Composable
private fun KindSection(selected: CardKind, onSelect: (CardKind) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.card_field_kind), style = MaterialTheme.typography.labelMedium)
        KindChips(selected, onSelect)
    }
}

@Composable
private fun StructuredView(card: CardDetail, shownDiagrams: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    card.card.title.ifBlank { stringResource(R.string.library_card_untitled) },
                    style = MaterialTheme.typography.headlineSmall,
                )
                if (card.card.summary.isNotBlank()) {
                    Text(card.card.summary, style = MaterialTheme.typography.bodyLarge)
                }
                val body = MermaidFences.strip(card.card.bodyMd, shownDiagrams)
                if (body.isNotBlank()) {
                    Text(body, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        LabeledText(
            stringResource(R.string.card_field_tags),
            card.tags.joinToString("  ") { "#$it" }.ifBlank { stringResource(R.string.card_none) },
        )
        LabeledText(
            stringResource(R.string.card_field_questions),
            card.questions.joinToString("\n") { "• $it" }.ifBlank { stringResource(R.string.card_none) },
        )
    }
}

@Composable
private fun LabeledText(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RawView(transcript: String?, ocr: List<String>, diagramFailed: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.card_raw_title), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.card_raw_note), style = MaterialTheme.typography.bodySmall)
        if (transcript.isNullOrBlank() && ocr.isEmpty()) {
            Text(stringResource(R.string.card_raw_missing), style = MaterialTheme.typography.bodyMedium)
        }
        if (!transcript.isNullOrBlank()) {
            SelectionContainer { Text(transcript, style = MaterialTheme.typography.bodyMedium) }
        }
        ocr.forEachIndexed { index, text ->
            Text(stringResource(R.string.card_raw_ocr_title, index + 1), style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Text(text.ifBlank { stringResource(R.string.card_raw_ocr_empty) }, style = MaterialTheme.typography.bodyMedium) }
        }
        if (diagramFailed) {
            Text(stringResource(R.string.card_raw_diagram_failed), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun EditForm(initial: CardEditForm, onCancel: () -> Unit, onSave: (CardEditForm) -> Unit) {
    var title by rememberSaveable { mutableStateOf(initial.title) }
    var summary by rememberSaveable { mutableStateOf(initial.summary) }
    var body by rememberSaveable { mutableStateOf(initial.body) }
    var tags by rememberSaveable { mutableStateOf(initial.tags) }
    var questions by rememberSaveable { mutableStateOf(initial.questions) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = title,
            onValueChange = { title = it },
            label = { Text(stringResource(R.string.card_field_title)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = summary,
            onValueChange = { summary = it },
            label = { Text(stringResource(R.string.card_field_summary)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = body,
            onValueChange = { body = it },
            label = { Text(stringResource(R.string.card_field_body)) },
            minLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = tags,
            onValueChange = { tags = it },
            label = { Text(stringResource(R.string.card_field_tags)) },
            supportingText = { Text(stringResource(R.string.card_field_tags_hint)) },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = questions,
            onValueChange = { questions = it },
            label = { Text(stringResource(R.string.card_field_questions)) },
            supportingText = { Text(stringResource(R.string.card_field_questions_hint)) },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { onSave(CardEditForm(title, summary, body, tags, questions)) }) {
                Text(stringResource(R.string.action_save))
            }
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
        }
    }
}

@Composable
private fun SourceSection(source: CardSource?, playingId: String?, onPlay: () -> Unit) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.card_source_title), style = MaterialTheme.typography.titleSmall)
        if (source == null || source.audioFile == null) {
            Text(stringResource(R.string.card_source_missing), style = MaterialTheme.typography.bodySmall)
        }
        if (source != null) {
            Text(
                listOfNotNull(formatDate(context, source.createdAt), source.durationMs?.let { formatDuration(it) })
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            if (source.audioFile != null) {
                OutlinedButton(onClick = onPlay) {
                    Text(stringResource(if (playingId == source.captureId) R.string.action_stop else R.string.action_play))
                }
            }
        }
    }
}
