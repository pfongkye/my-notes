package dev.pfongkye.ideas.learn.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.DefaultsField
import dev.pfongkye.ideas.learn.settings.LearningDefaults

/**
 * What the user typed, before it is saved. Numbers stay text so a half-typed value is never lost. [toDefaults] turns an
 * unreadable number into -1, which [DefaultsField.accepts] refuses, so one check covers both typos and ranges.
 */
data class DefaultsDraft(
    val numbers: Map<DefaultsField, String>,
    val interleaving: Boolean,
    val auto: Boolean,
    val reminders: Boolean,
    val hardFirst: Boolean,
) {
    fun toDefaults(base: LearningDefaults): LearningDefaults {
        fun n(field: DefaultsField) = numbers[field]?.trim()?.toIntOrNull() ?: -1
        return base.copy(
            targetRetentionPercent = n(DefaultsField.RETENTION),
            newCardsPerDay = n(DefaultsField.NEW_CARDS),
            maxReviewsPerDay = n(DefaultsField.MAX_REVIEWS),
            sessionMinutes = n(DefaultsField.SESSION_MINUTES),
            interleavingMix = n(DefaultsField.MIX),
            quizSize = n(DefaultsField.QUIZ_SIZE),
            fixedDifficultyLevel = n(DefaultsField.FIXED_LEVEL),
            streakFreezePerWeek = n(DefaultsField.STREAK_FREEZE),
            dailyTimeCapMinutes = n(DefaultsField.DAILY_CAP),
            interleavingEnabled = interleaving,
            difficultyAuto = auto,
            remindersEnabled = reminders,
            hardFirst = hardFirst,
        )
    }

    /** Fields to flag. A field that does not apply (mix while interleaving is off, level while Auto) is not flagged. */
    fun invalid(base: LearningDefaults): Set<DefaultsField> = toDefaults(base).invalidFields().filter {
        !(it == DefaultsField.MIX && !interleaving) && !(it == DefaultsField.FIXED_LEVEL && auto)
    }.toSet()

    companion object {
        fun from(d: LearningDefaults) = DefaultsDraft(
            numbers = DefaultsField.entries.associateWith { it.valueOf(d).toString() },
            interleaving = d.interleavingEnabled,
            auto = d.difficultyAuto,
            reminders = d.remindersEnabled,
            hardFirst = d.hardFirst,
        )
    }
}

/**
 * Edit screen of the learning defaults of the active profile (R28.2). Each value shows the default of an adult and of a
 * child profile next to it, and the allowed range. [onSave] gets values that already passed the range check of the
 * screen. Saving a child profile asks the parent gate in the view model.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LearnDefaultsEditScreen(
    kind: LearnerKind,
    current: LearningDefaults,
    denied: Boolean,
    onSave: (LearningDefaults) -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    var draft by remember(current) { mutableStateOf(DefaultsDraft.from(current)) }
    val adult = LearningDefaults.forKind(LearnerKind.ADULT)
    val child = LearningDefaults.forKind(LearnerKind.CHILD)
    val invalid = draft.invalid(current)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_defaults_edit_title)) },
                navigationIcon = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.learn_defaults_edit_intro), style = MaterialTheme.typography.bodyMedium)
            if (kind == LearnerKind.CHILD) Text(stringResource(R.string.learn_defaults_edit_child), style = MaterialTheme.typography.bodyMedium)
            if (denied) Text(stringResource(R.string.learn_defaults_denied), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            fun number(field: DefaultsField, text: String) {
                draft = draft.copy(numbers = draft.numbers + (field to text))
            }
            NumberCard(R.string.learn_default_retention, DefaultsField.RETENTION, draft, invalid, adult, child, ::number)
            NumberCard(R.string.learn_default_new_cards, DefaultsField.NEW_CARDS, draft, invalid, adult, child, ::number)
            NumberCard(R.string.learn_default_reviews, DefaultsField.MAX_REVIEWS, draft, invalid, adult, child, ::number)
            NumberCard(R.string.learn_default_session, DefaultsField.SESSION_MINUTES, draft, invalid, adult, child, ::number)
            SwitchCard(
                R.string.learn_default_interleaving_on, draft.interleaving,
                onOff(adult.interleavingEnabled), onOff(child.interleavingEnabled),
            ) { draft = draft.copy(interleaving = it) }
            if (draft.interleaving) NumberCard(R.string.learn_default_interleaving, DefaultsField.MIX, draft, invalid, adult, child, ::number)
            NumberCard(R.string.learn_default_quiz, DefaultsField.QUIZ_SIZE, draft, invalid, adult, child, ::number)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(stringResource(R.string.learn_default_difficulty_mode), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = draft.auto, onClick = { draft = draft.copy(auto = true) }, label = { Text(stringResource(R.string.learn_value_auto)) })
                        FilterChip(selected = !draft.auto, onClick = { draft = draft.copy(auto = false) }, label = { Text(stringResource(R.string.learn_value_fixed)) })
                    }
                    DefaultPair(stringResource(R.string.learn_value_auto), stringResource(R.string.learn_value_auto))
                }
            }
            if (!draft.auto) NumberCard(R.string.learn_default_level, DefaultsField.FIXED_LEVEL, draft, invalid, adult, child, ::number)
            SwitchCard(
                R.string.learn_default_hard_first, draft.hardFirst, onOff(adult.hardFirst), onOff(child.hardFirst),
            ) { draft = draft.copy(hardFirst = it) }
            SwitchCard(
                R.string.learn_default_reminders, draft.reminders, onOff(adult.remindersEnabled), onOff(child.remindersEnabled),
            ) { draft = draft.copy(reminders = it) }
            NumberCard(R.string.learn_default_freeze, DefaultsField.STREAK_FREEZE, draft, invalid, adult, child, ::number)
            NumberCard(R.string.learn_default_cap, DefaultsField.DAILY_CAP, draft, invalid, adult, child, ::number)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = invalid.isEmpty(), onClick = { onSave(draft.toDefaults(current)) }) { Text(stringResource(R.string.action_save)) }
                OutlinedButton(onClick = onReset) { Text(stringResource(R.string.learn_defaults_reset)) }
                TextButton(onClick = onClose) { Text(stringResource(R.string.action_cancel)) }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun onOff(value: Boolean) = stringResource(if (value) R.string.learn_value_on else R.string.learn_value_off)

/** "Default: adult 10, child 5", the same line under every value. */
@Composable
private fun DefaultPair(adult: String, child: String) {
    Text(stringResource(R.string.learn_defaults_default_pair, adult, child), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SwitchCard(label: Int, checked: Boolean, adult: String, child: String, onChange: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Switch(checked = checked, onCheckedChange = onChange)
            }
            DefaultPair(adult, child)
        }
    }
}

@Composable
private fun NumberCard(
    label: Int,
    field: DefaultsField,
    draft: DefaultsDraft,
    invalid: Set<DefaultsField>,
    adult: LearningDefaults,
    child: LearningDefaults,
    onChange: (DefaultsField, String) -> Unit,
) {
    val isCap = field == DefaultsField.DAILY_CAP
    val bad = field in invalid
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedTextField(
                value = draft.numbers[field].orEmpty(),
                onValueChange = { onChange(field, it.filter(Char::isDigit).take(4)) },
                label = { Text(stringResource(label)) },
                suffix = { Text(unit(field)) },
                singleLine = true,
                isError = bad,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                supportingText = {
                    Text(
                        when {
                            bad && isCap -> stringResource(R.string.learn_defaults_invalid_cap, field.min, field.max)
                            bad -> stringResource(R.string.learn_defaults_invalid, field.min, field.max)
                            isCap -> stringResource(R.string.learn_defaults_range_cap, field.min, field.max)
                            else -> stringResource(R.string.learn_defaults_range, field.min, field.max)
                        },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DefaultPair(valueText(field, field.valueOf(adult)), valueText(field, field.valueOf(child)))
        }
    }
}

@Composable
private fun unit(field: DefaultsField): String = when (field) {
    DefaultsField.RETENTION -> "%"
    DefaultsField.SESSION_MINUTES, DefaultsField.DAILY_CAP -> stringResource(R.string.learn_unit_minutes)
    DefaultsField.STREAK_FREEZE -> stringResource(R.string.learn_unit_per_week)
    else -> ""
}

@Composable
private fun valueText(field: DefaultsField, value: Int): String = when (field) {
    DefaultsField.RETENTION -> stringResource(R.string.learn_value_percent, value)
    DefaultsField.SESSION_MINUTES -> stringResource(R.string.learn_value_minutes, value)
    DefaultsField.DAILY_CAP -> if (value == 0) stringResource(R.string.learn_value_none) else stringResource(R.string.learn_value_minutes, value)
    DefaultsField.STREAK_FREEZE -> stringResource(R.string.learn_value_per_week, value)
    DefaultsField.FIXED_LEVEL -> stringResource(R.string.learn_value_level, value)
    else -> stringResource(R.string.learn_value_count, value)
}
