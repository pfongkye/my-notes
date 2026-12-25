package dev.pfongkye.ideas.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Picks a date, then optionally a time. [onPick] gets the epoch ms and whether a time was chosen. With [allowNoTime]
 * the time step has a "No time" button (day only). [onRemove], when given, adds a "Remove date" button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimePicker(
    initialMillis: Long?,
    zone: ZoneId,
    askTime: Boolean,
    allowNoTime: Boolean,
    onPick: (millis: Long, hasTime: Boolean) -> Unit,
    onDismiss: () -> Unit,
    onRemove: (() -> Unit)? = null,
) {
    var pickedDate by rememberSaveable { mutableStateOf<Long?>(null) }
    val initialDate = (initialMillis?.let { DueDates.dateOf(it, zone) } ?: LocalDate.now(zone))
    if (pickedDate == null) {
        // The date picker works in UTC midnight.
        val state = rememberDatePickerState(initialSelectedDateMillis = initialDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        val day = Instant.ofEpochMilli(state.selectedDateMillis ?: return@TextButton).atZone(ZoneOffset.UTC).toLocalDate()
                        if (askTime) pickedDate = day.toEpochDay() else onPick(DueDates.dateOnly(day, zone), false)
                    },
                ) { Text(stringResource(R.string.action_ok)) }
            },
            dismissButton = {
                Column {
                    if (onRemove != null) TextButton(onClick = onRemove) { Text(stringResource(R.string.due_remove)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                }
            },
        ) { DatePicker(state) }
    } else {
        val day = LocalDate.ofEpochDay(pickedDate!!)
        val time = initialMillis?.let { DueDates.timeOf(it, zone) } ?: DueDates.DEFAULT_REMINDER_TIME
        val context = LocalContext.current
        val timeState = rememberTimePickerState(time.hour, time.minute, DateFormat.is24HourFormat(context))
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.due_pick_time)) },
            text = { TimePicker(timeState) },
            confirmButton = {
                TextButton(onClick = { onPick(DueDates.withTime(day, LocalTime.of(timeState.hour, timeState.minute), zone), true) }) {
                    Text(stringResource(R.string.action_ok))
                }
            },
            dismissButton = {
                Column(verticalArrangement = Arrangement.spacedBy(0.dp), modifier = Modifier.fillMaxWidth()) {
                    if (allowNoTime) TextButton(onClick = { onPick(DueDates.dateOnly(day, zone), false) }) { Text(stringResource(R.string.due_no_time)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                }
            },
        )
    }
}
