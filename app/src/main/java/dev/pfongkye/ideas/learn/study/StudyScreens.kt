package dev.pfongkye.ideas.learn.study

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.engine.DifficultyLevel

/** Dispatches the study screen that is open. The Learn home shows itself when [StudyState.screen] is null. */
@Composable
fun StudyScreens(state: StudyState, actions: StudyActions) {
    when (state.screen) {
        StudyScreen.REVIEW -> ReviewScreen(state.review, actions)
        StudyScreen.SKILLS -> SkillsScreen(state, actions)
        StudyScreen.CARDS -> CardsScreen(state, actions)
        StudyScreen.CARD_FORM -> CardFormScreen(state, actions)
        null -> Unit
    }
}

/** Due count, XP, streak and the entries of step 2, shown on the Learn home. */
@Composable
fun StudyHomeSection(summary: StudySummary, actions: StudyActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.learn_review_xp, summary.totalXp), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.learn_review_streak, summary.streak), style = MaterialTheme.typography.titleSmall)
        }
        Button(onClick = actions.onOpenReview, modifier = Modifier.fillMaxWidth()) {
            val due = if (summary.dueCount > 0) stringResource(R.string.learn_review_home_due, summary.dueCount) else stringResource(R.string.learn_review_home_nothing_due)
            Text(stringResource(R.string.learn_review_home_review) + ": " + due)
        }
        OutlinedButton(onClick = actions.onOpenSkills, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.learn_review_home_skills))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudyScaffold(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) }, navigationIcon = { TextButton(onClick = onBack) { Text(stringResource(R.string.action_back)) } })
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
fun SkillsScreen(state: StudyState, actions: StudyActions) {
    var title by rememberSaveable { mutableStateOf("") }
    var renaming by rememberSaveable { mutableStateOf<Long?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    StudyScaffold(stringResource(R.string.learn_review_skills_title), actions.onBack) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text(stringResource(R.string.learn_review_skill_new)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(enabled = title.isNotBlank(), onClick = { actions.onAddSkill(title); title = "" }) { Text(stringResource(R.string.learn_review_skill_add)) }
        }
        if (state.skills.isEmpty()) Text(stringResource(R.string.learn_review_skills_empty), style = MaterialTheme.typography.bodyMedium)
        state.skills.forEach { skill ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (renaming == skill.id) {
                        OutlinedTextField(value = renameText, onValueChange = { renameText = it }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row {
                            TextButton(onClick = { actions.onRenameSkill(skill.id, renameText); renaming = null }) { Text(stringResource(R.string.action_save)) }
                            TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.action_cancel)) }
                        }
                    } else {
                        Text(
                            skill.title,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { actions.onOpenCards(skill.id) },
                        )
                        val line = stringResource(R.string.learn_review_skill_line, skill.level, skill.cardCount)
                        Text(if (skill.mastered) line + ". " + stringResource(R.string.learn_review_skill_mastered) else line, style = MaterialTheme.typography.bodySmall)
                        Row {
                            TextButton(onClick = { actions.onOpenCards(skill.id) }) { Text(stringResource(R.string.learn_review_skill_cards)) }
                            TextButton(onClick = { renaming = skill.id; renameText = skill.title }) { Text(stringResource(R.string.learn_review_skill_rename)) }
                            TextButton(onClick = { deleting = skill.id }) { Text(stringResource(R.string.learn_review_skill_delete)) }
                        }
                    }
                }
            }
        }
    }
    val target = state.skills.firstOrNull { it.id == deleting }
    if (target != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.learn_review_skill_delete_title)) },
            text = { Text(stringResource(R.string.learn_review_skill_delete_body, target.title)) },
            confirmButton = { TextButton(onClick = { deleting = null; actions.onDeleteSkill(target.id) }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
fun CardsScreen(state: StudyState, actions: StudyActions) {
    val skill = state.skill
    StudyScaffold(stringResource(R.string.learn_review_cards_title, skill?.title.orEmpty()), actions.onBack) {
        Button(onClick = actions.onNewCard, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.learn_review_card_new)) }
        Text(stringResource(R.string.learn_review_cards_chunk_hint), style = MaterialTheme.typography.bodySmall)
        if (state.cards.isEmpty()) Text(stringResource(R.string.learn_review_cards_empty), style = MaterialTheme.typography.bodyMedium)
        state.cards.forEach { card ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(card.prompt, style = MaterialTheme.typography.titleSmall)
                    Text(card.answer, style = MaterialTheme.typography.bodyMedium)
                    val status = when (card.status) {
                        CardReviewStatus.PENDING -> stringResource(R.string.learn_review_card_pending) + ", "
                        CardReviewStatus.REJECTED -> stringResource(R.string.learn_review_card_rejected) + ", "
                        CardReviewStatus.ACCEPTED -> ""
                    }
                    Text(status + typeLabel(card.type) + ", " + levelLabel(card.level), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { actions.onDeleteCard(card.id) }) { Text(stringResource(R.string.learn_review_card_delete)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CardFormScreen(state: StudyState, actions: StudyActions) {
    var type by rememberSaveable { mutableStateOf(CardType.SHORT) }
    var level by rememberSaveable { mutableStateOf(DifficultyLevel.Recall) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var answer by rememberSaveable { mutableStateOf("") }
    var options by rememberSaveable { mutableStateOf("") }
    StudyScaffold(stringResource(R.string.learn_review_card_new), actions.onBack) {
        Text(stringResource(R.string.learn_review_field_type), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CardType.entries.forEach { option -> FilterChip(selected = type == option, onClick = { type = option }, label = { Text(typeLabel(option)) }) }
        }
        Text(stringResource(R.string.learn_review_field_level), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DifficultyLevel.entries.forEach { option -> FilterChip(selected = level == option, onClick = { level = option }, label = { Text(levelLabel(option)) }) }
        }
        OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text(stringResource(R.string.learn_review_field_prompt)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        OutlinedTextField(value = answer, onValueChange = { answer = it }, label = { Text(stringResource(R.string.learn_review_field_answer)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
        if (type == CardType.MULTIPLE_CHOICE) {
            OutlinedTextField(value = options, onValueChange = { options = it }, label = { Text(stringResource(R.string.learn_review_field_options)) }, modifier = Modifier.fillMaxWidth(), minLines = 3)
            Text(stringResource(R.string.learn_review_options_hint), style = MaterialTheme.typography.bodySmall)
        }
        Button(
            enabled = prompt.isNotBlank() && answer.isNotBlank(),
            onClick = { actions.onSaveCard(type, level, prompt, answer, options) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.learn_review_card_save)) }
    }
}

@Composable
private fun typeLabel(type: CardType) = stringResource(
    when (type) {
        CardType.CLOZE -> R.string.learn_review_type_cloze
        CardType.SHORT -> R.string.learn_review_type_short
        CardType.MULTIPLE_CHOICE -> R.string.learn_review_type_choice
        CardType.SCENARIO -> R.string.learn_review_type_scenario
    },
)

@Composable
private fun levelLabel(level: DifficultyLevel) = stringResource(
    when (level) {
        DifficultyLevel.Recognition -> R.string.learn_review_level_recognition
        DifficultyLevel.Recall -> R.string.learn_review_level_recall
        DifficultyLevel.Apply -> R.string.learn_review_level_apply
        DifficultyLevel.Transfer -> R.string.learn_review_level_transfer
    },
)
