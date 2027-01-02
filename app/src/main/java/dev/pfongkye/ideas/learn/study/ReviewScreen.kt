package dev.pfongkye.ideas.learn.study

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.selection.selectable
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.srs.Rating
import java.time.Duration

/** The active recall screen (R30): prompt first, answer hidden until the user commits, then the four rating buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewScreen(ui: ReviewUi, actions: StudyActions) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_review_title)) },
                actions = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.learn_review_stop)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ReviewHeader(ui)
            ui.feedback?.let { FeedbackBanner(it) }
            when (ui.stage) {
                ReviewStage.LOADING -> Unit
                ReviewStage.ASKING, ReviewStage.ANSWER -> ReviewCardBody(ui, actions)
                ReviewStage.BREAK -> BreakBody(ui, actions)
                ReviewStage.EMPTY -> EmptyBody(ui, actions)
                ReviewStage.FINISHED -> FinishedBody(ui, actions)
            }
        }
    }
}

@Composable
private fun ReviewHeader(ui: ReviewUi) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.learn_review_xp, ui.totalXp), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.learn_review_streak, ui.streak), style = MaterialTheme.typography.titleSmall)
    }
    if (ui.total > 0) {
        val shown = if (ui.stage == ReviewStage.ASKING || ui.stage == ReviewStage.ANSWER) ui.done + 1 else ui.done
        Text(stringResource(R.string.learn_review_progress, shown.coerceAtMost(ui.total), ui.total), style = MaterialTheme.typography.bodySmall)
        LinearProgressIndicator(progress = { ui.done.toFloat() / ui.total }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun FeedbackBanner(feedback: ReviewFeedback) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.learn_review_xp_gained, feedback.xp), style = MaterialTheme.typography.titleSmall)
            if (feedback.calibration != null) Text(stringResource(R.string.learn_review_calibration_note), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReviewCardBody(ui: ReviewUi, actions: StudyActions) {
    val card = ui.card ?: return
    val asking = ui.stage == ReviewStage.ASKING
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(card.prompt, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
    }
    if (card.isChoice) {
        Column(modifier = Modifier.fillMaxWidth()) {
            card.options.forEachIndexed { i, option ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().selectable(selected = ui.picked == i, enabled = asking, role = Role.RadioButton) { actions.onPick(i) },
                ) {
                    RadioButton(selected = ui.picked == i, onClick = null, enabled = asking, modifier = Modifier.padding(end = 8.dp))
                    Text(option, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    } else if (card.needsAttempt) {
        OutlinedTextField(
            value = ui.attempt,
            onValueChange = actions.onAttempt,
            enabled = asking,
            label = { Text(stringResource(R.string.learn_review_attempt_label)) },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
        )
        if (asking) Text(stringResource(R.string.learn_review_attempt_hint), style = MaterialTheme.typography.bodySmall)
    } else if (card.asksConfidence && asking) {
        Text(stringResource(R.string.learn_review_confidence_question), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Confidence.entries.forEach { c ->
                FilterChip(selected = ui.confidence == c, onClick = { actions.onConfidence(c) }, label = { Text(confidenceLabel(c)) })
            }
        }
    }
    if (asking) {
        val label = when {
            card.isChoice -> R.string.learn_review_check_choice
            card.needsAttempt -> R.string.learn_review_submit_attempt
            else -> R.string.learn_review_show_answer
        }
        Button(onClick = actions.onReveal, enabled = ui.canReveal, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
    } else {
        AnswerBody(ui, actions)
    }
}

@Composable
private fun AnswerBody(ui: ReviewUi, actions: StudyActions) {
    val card = ui.card ?: return
    if (card.isChoice) {
        val correct = ui.picked?.let { card.options.getOrNull(it) } == card.answer
        Text(
            stringResource(if (correct) R.string.learn_review_choice_correct else R.string.learn_review_choice_wrong),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(if (card.needsAttempt) R.string.learn_review_worked_example else R.string.learn_review_answer),
                style = MaterialTheme.typography.labelMedium,
            )
            Text(card.answer, style = MaterialTheme.typography.bodyLarge)
        }
    }
    Text(stringResource(R.string.learn_review_rate_question), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Rating.entries.forEach { rating ->
            OutlinedButton(onClick = { actions.onRate(rating) }, modifier = Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(ratingLabel(rating), style = MaterialTheme.typography.labelLarge)
                    ui.intervals[rating]?.let { Text(intervalLabel(it), style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}

@Composable
private fun BreakBody(ui: ReviewUi, actions: StudyActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.learn_review_break_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(if (ui.breakReason == BreakReason.DailyCap) R.string.learn_review_break_daily else R.string.learn_review_break_session),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.learn_review_finished_body, ui.done, ui.sessionXp), style = MaterialTheme.typography.bodySmall)
        }
    }
    if (ui.breakReason == BreakReason.SessionLength) {
        OutlinedButton(onClick = actions.onNewSession, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_break_continue)) }
    }
    Button(onClick = actions.onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_break_done)) }
}

@Composable
private fun EmptyBody(ui: ReviewUi, actions: StudyActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.learn_review_empty_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    when (ui.emptyReason) {
                        EmptyReason.DailyLimit -> R.string.learn_review_empty_limit
                        EmptyReason.TimeCap -> R.string.learn_review_empty_time
                        else -> R.string.learn_review_empty_body
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    Button(onClick = actions.onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_break_done)) }
}

@Composable
private fun FinishedBody(ui: ReviewUi, actions: StudyActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.learn_review_finished_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.learn_review_finished_body, ui.done, ui.sessionXp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    OutlinedButton(onClick = actions.onNewSession, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_break_continue)) }
    Button(onClick = actions.onBack, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_break_done)) }
}

@Composable
private fun confidenceLabel(c: Confidence) = stringResource(
    when (c) {
        Confidence.Low -> R.string.learn_review_confidence_low
        Confidence.Medium -> R.string.learn_review_confidence_medium
        Confidence.High -> R.string.learn_review_confidence_high
    },
)

@Composable
private fun ratingLabel(r: Rating) = stringResource(
    when (r) {
        Rating.Again -> R.string.learn_review_again
        Rating.Hard -> R.string.learn_review_hard
        Rating.Good -> R.string.learn_review_good
        Rating.Easy -> R.string.learn_review_easy
    },
)

/** "1 min", "10 min", "3 h", "4 d", "2 mo": the interval a rating would give. */
@Composable
fun intervalLabel(d: Duration): String = when {
    d < Duration.ofHours(1) -> stringResource(R.string.learn_review_interval_minutes, d.toMinutes().coerceAtLeast(1).toInt())
    d < Duration.ofDays(1) -> stringResource(R.string.learn_review_interval_hours, d.toHours().toInt())
    d < Duration.ofDays(60) -> stringResource(R.string.learn_review_interval_days, d.toDays().toInt())
    else -> stringResource(R.string.learn_review_interval_months, (d.toDays() / 30).toInt())
}
