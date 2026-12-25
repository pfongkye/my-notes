package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import java.time.ZoneId

/** What the checklist can do. The detail screen wires these to the view model. */
class ChecklistActions(
    val onAdd: (String) -> Unit = {},
    val onEditText: (taskId: String, text: String) -> Unit = { _, _ -> },
    val onToggle: (taskId: String, done: Boolean) -> Unit = { _, _ -> },
    val onDelete: (taskId: String) -> Unit = {},
    /** -1 moves the item up, +1 down. */
    val onMove: (taskId: String, delta: Int) -> Unit = { _, _ -> },
    val onSetDue: (taskId: String, dueAt: Long?, hasTime: Boolean) -> Unit = { _, _, _ -> },
)

/**
 * The checklist of a card. Shown for every kind: open for a to-do, a collapsed "Add checklist" for an idea or a note
 * with no items. Reordering uses up and down buttons, not drag, so it works with TalkBack.
 */
@Composable
fun ChecklistSection(
    tasks: List<CardTaskEntity>,
    kind: CardKind,
    status: CardStatus,
    actions: ChecklistActions,
    nowMillis: Long,
    zone: ZoneId,
    modifier: Modifier = Modifier,
    /** Hands a task with a due date to the calendar app. */
    onAddToCalendar: (CardTaskEntity) -> Unit = {},
    /** False when the notification permission is missing: a hint says reminders are off. */
    notificationsAllowed: Boolean = true,
    onOpenNotificationSettings: () -> Unit = {},
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val open = kind == CardKind.TODO || tasks.isNotEmpty() || expanded
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!open) {
            OutlinedButton(onClick = { expanded = true }) { Text(stringResource(R.string.checklist_add)) }
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.checklist_title), style = MaterialTheme.typography.titleSmall)
            if (tasks.isNotEmpty()) {
                Text(DueDates.progress(tasks.count { it.done }, tasks.size), style = MaterialTheme.typography.labelMedium)
            }
        }
        if (status == CardStatus.INBOX && tasks.isNotEmpty()) {
            Text(stringResource(R.string.checklist_ai_banner), style = MaterialTheme.typography.bodySmall)
        }
        if (tasks.isEmpty()) Text(stringResource(R.string.checklist_empty), style = MaterialTheme.typography.bodySmall)
        tasks.forEachIndexed { index, task ->
            TaskRow(task, isFirst = index == 0, isLast = index == tasks.lastIndex, actions, nowMillis, zone, onAddToCalendar)
        }
        AddTaskField(actions.onAdd)
        val hasOpenDue = tasks.any { it.dueAt != null && !it.done }
        if (hasOpenDue && status != CardStatus.KEPT) {
            Text(stringResource(R.string.checklist_reminder_hint), style = MaterialTheme.typography.bodySmall)
        }
        if (hasOpenDue && !notificationsAllowed) {
            Text(stringResource(R.string.checklist_notifications_off), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onOpenNotificationSettings) { Text(stringResource(R.string.checklist_notifications_settings)) }
        }
    }
}

@Composable
private fun TaskRow(
    task: CardTaskEntity,
    isFirst: Boolean,
    isLast: Boolean,
    actions: ChecklistActions,
    nowMillis: Long,
    zone: ZoneId,
    onAddToCalendar: (CardTaskEntity) -> Unit,
) {
    var editing by rememberSaveable(task.id) { mutableStateOf(false) }
    var picking by rememberSaveable(task.id) { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = task.done, onCheckedChange = { actions.onToggle(task.id, it) })
            if (editing) {
                var text by rememberSaveable(task.id) { mutableStateOf(task.text) }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        if (text.isNotBlank()) actions.onEditText(task.id, text)
                        editing = false
                    }),
                )
                TextButton(onClick = {
                    if (text.isNotBlank()) actions.onEditText(task.id, text)
                    editing = false
                }) { Text(stringResource(R.string.action_save)) }
            } else {
                Text(
                    task.text,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    textDecoration = if (task.done) TextDecoration.LineThrough else null,
                    color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
                TextButton(onClick = { editing = true }) { Text(stringResource(R.string.action_edit)) }
            }
        }
        Row(
            modifier = Modifier.padding(start = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            DueChip(task, nowMillis, zone, onClick = { picking = true })
            if (task.dueAt != null) {
                IconButton(onClick = { onAddToCalendar(task) }, modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)) {
                    Icon(SearchIcons.Calendar, contentDescription = stringResource(R.string.calendar_add))
                }
            }
        }
        Row(
            modifier = Modifier.padding(start = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val moveUp = stringResource(R.string.checklist_move_up)
            val moveDown = stringResource(R.string.checklist_move_down)
            val delete = stringResource(R.string.checklist_delete)
            TextButton(
                onClick = { actions.onMove(task.id, -1) },
                enabled = !isFirst,
                modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = moveUp },
            ) { Text("\u25B2") }
            TextButton(
                onClick = { actions.onMove(task.id, 1) },
                enabled = !isLast,
                modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = moveDown },
            ) { Text("\u25BC") }
            TextButton(
                onClick = { actions.onDelete(task.id) },
                modifier = Modifier.widthIn(min = 48.dp).semantics { contentDescription = delete },
            ) { Text("\u2715") }
        }
    }
    if (picking) {
        DateTimePicker(
            initialMillis = task.dueAt,
            zone = zone,
            askTime = true,
            allowNoTime = true,
            onPick = { millis, hasTime ->
                picking = false
                actions.onSetDue(task.id, millis, hasTime)
            },
            onDismiss = { picking = false },
            onRemove = task.dueAt?.let {
                {
                    picking = false
                    actions.onSetDue(task.id, null, false)
                }
            },
        )
    }
}

@Composable
private fun DueChip(task: CardTaskEntity, nowMillis: Long, zone: ZoneId, onClick: () -> Unit) {
    val dueAt = task.dueAt
    if (dueAt == null) {
        AssistChip(onClick = onClick, label = { Text(stringResource(R.string.due_add)) })
        return
    }
    val overdue = !task.done && DueDates.isOverdue(dueAt, task.dueHasTime, nowMillis, zone)
    val text = DueDates.format(dueAt, task.dueHasTime, zone)
    val colors = if (overdue) {
        AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.error)
    } else {
        AssistChipDefaults.assistChipColors()
    }
    val border = if (overdue) {
        AssistChipDefaults.assistChipBorder(enabled = true, borderColor = MaterialTheme.colorScheme.error)
    } else {
        AssistChipDefaults.assistChipBorder(enabled = true)
    }
    AssistChip(
        onClick = onClick,
        colors = colors,
        border = border,
        label = { Text(if (overdue) stringResource(R.string.due_overdue, text) else text) },
    )
}

@Composable
private fun AddTaskField(onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    val submit = {
        if (text.isNotBlank()) {
            onAdd(text)
            text = ""
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text(stringResource(R.string.checklist_new_item)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
        )
        Button(onClick = { submit() }, enabled = text.isNotBlank(), modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.checklist_add_item))
        }
    }
}

/** The event date of a card: start, optional end, all-day. Editable on any kind. */
@Composable
fun EventSection(
    start: Long?,
    end: Long?,
    allDay: Boolean,
    onSet: (start: Long?, end: Long?, allDay: Boolean) -> Unit,
    zone: ZoneId,
    modifier: Modifier = Modifier,
    /** Hands the event dates to the calendar app. Null hides the button. */
    onAddToCalendar: (() -> Unit)? = null,
) {
    var picking by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.event_title), style = MaterialTheme.typography.titleSmall)
        if (start == null) {
            OutlinedButton(onClick = { picking = PICK_START }) { Text(stringResource(R.string.event_add)) }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.event_all_day), modifier = Modifier.weight(1f))
                Switch(checked = allDay, onCheckedChange = { onSet(start, end, it) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.event_start), modifier = Modifier.width(72.dp))
                AssistChip(onClick = { picking = PICK_START }, label = { Text(DueDates.format(start, !allDay, zone)) })
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.event_end), modifier = Modifier.width(72.dp))
                AssistChip(
                    onClick = { picking = PICK_END },
                    label = { Text(end?.let { DueDates.format(it, !allDay, zone) } ?: stringResource(R.string.event_no_end)) },
                )
            }
            if (onAddToCalendar != null) {
                OutlinedButton(onClick = onAddToCalendar, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(SearchIcons.Calendar, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.calendar_add))
                }
            }
            TextButton(onClick = { onSet(null, null, false) }) { Text(stringResource(R.string.event_remove)) }
        }
    }
    when (picking) {
        PICK_START, PICK_END -> {
            val isStart = picking == PICK_START
            DateTimePicker(
                initialMillis = if (isStart) start else end ?: start,
                zone = zone,
                askTime = !allDay,
                allowNoTime = false,
                onPick = { millis, _ ->
                    picking = null
                    if (isStart) onSet(millis, end, allDay) else onSet(start, millis, allDay)
                },
                onDismiss = { picking = null },
                onRemove = if (!isStart && end != null) {
                    {
                        picking = null
                        onSet(start, null, allDay)
                    }
                } else {
                    null
                },
            )
        }
    }
}

private const val PICK_START = "start"
private const val PICK_END = "end"
