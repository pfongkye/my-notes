package dev.pfongkye.ideas.learn.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.study.StudyActions
import dev.pfongkye.ideas.learn.study.StudyHomeSection
import dev.pfongkye.ideas.learn.study.StudyScreens
import dev.pfongkye.ideas.learn.study.StudyState
import dev.pfongkye.ideas.learn.study.StudySummary

/**
 * The Learn tab: the profile picker when no profile is open, the profile form, or the home of the open profile. The
 * settings screen is separate (Settings > Modules > Learn), see [LearnSettingsScreen].
 */
@Composable
fun LearnModule(state: LearnState, actions: LearnActions, study: StudyState = StudyState(), studyActions: StudyActions = StudyActions()) {
    BackHandler(enabled = state.editor != null) { actions.onCancelEditor() }
    BackHandler(enabled = state.editor == null && study.screen != null) { studyActions.onBack() }
    when {
        !state.loaded -> Box(Modifier.fillMaxSize())
        state.editor != null -> LearnProfileEditor(state, state.editor, actions)
        state.active == null -> LearnProfilePicker(state, actions)
        study.screen != null -> StudyScreens(study, studyActions)
        else -> LearnHome(state.active!!, actions, study.summary, studyActions)
    }
}

@Composable
fun LearnAvatarBadge(name: String, avatar: LearnAvatar, size: Int = 40) {
    Box(
        modifier = Modifier.size(size.dp).clip(CircleShape).background(Color(avatar.argb)),
        contentAlignment = Alignment.Center,
    ) {
        Text(LearnAvatar.initials(name), color = Color.White, style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun kindLabel(kind: LearnerKind) =
    stringResource(if (kind == LearnerKind.CHILD) R.string.learn_kind_child else R.string.learn_kind_adult)

@Composable
private fun languageLabel(language: ContentLanguage) =
    stringResource(if (language == ContentLanguage.FR) R.string.learn_language_fr else R.string.learn_language_en)

@Composable
private fun avatarLabel(avatar: LearnAvatar) = stringResource(
    when (avatar) {
        LearnAvatar.BLUE -> R.string.learn_avatar_blue
        LearnAvatar.GREEN -> R.string.learn_avatar_green
        LearnAvatar.ORANGE -> R.string.learn_avatar_orange
        LearnAvatar.PURPLE -> R.string.learn_avatar_purple
        LearnAvatar.TEAL -> R.string.learn_avatar_teal
        LearnAvatar.RED -> R.string.learn_avatar_red
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnProfilePicker(state: LearnState, actions: LearnActions) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.learn_picker_title)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.profiles.isEmpty()) {
                Text(stringResource(R.string.learn_picker_empty), style = MaterialTheme.typography.bodyMedium)
            }
            state.profiles.forEach { profile ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.weight(1f).clickable(role = Role.Button) { actions.onSelectProfile(profile.id) },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            LearnAvatarBadge(profile.name, profile.avatar)
                            Column(modifier = Modifier.padding(start = 12.dp)) {
                                Text(profile.name, style = MaterialTheme.typography.titleSmall)
                                val kind = kindLabel(profile.kind)
                                Text(
                                    if (profile.level.isBlank()) {
                                        stringResource(R.string.learn_profile_line, kind, languageLabel(profile.language))
                                    } else {
                                        stringResource(R.string.learn_profile_line_level, kind, profile.level, languageLabel(profile.language))
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        TextButton(onClick = { actions.onEditProfile(profile.id) }) { Text(stringResource(R.string.learn_profile_edit)) }
                    }
                }
            }
            Button(onClick = actions.onNewProfile, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_profile_new))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LearnProfileEditor(state: LearnState, editor: LearnEditorState, actions: LearnActions) {
    val existing = editor.profileId?.let { id -> state.profiles.firstOrNull { it.id == id } }
    var name by rememberSaveable(editor.profileId) { mutableStateOf(existing?.name.orEmpty()) }
    var level by rememberSaveable(editor.profileId) { mutableStateOf(existing?.level.orEmpty()) }
    var kind by rememberSaveable(editor.profileId) { mutableStateOf(existing?.kind ?: LearnerKind.ADULT) }
    var language by rememberSaveable(editor.profileId) { mutableStateOf(existing?.language ?: ContentLanguage.FR) }
    var avatar by rememberSaveable(editor.profileId) { mutableStateOf(existing?.avatar ?: LearnAvatar.BLUE) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (existing == null) R.string.learn_editor_title_new else R.string.learn_editor_title_edit)) },
                navigationIcon = { TextButton(onClick = actions.onCancelEditor) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.learn_field_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = level,
                onValueChange = { level = it },
                label = { Text(stringResource(R.string.learn_field_level)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(stringResource(R.string.learn_field_kind), style = MaterialTheme.typography.titleSmall)
            if (existing == null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LearnerKind.entries.forEach { option ->
                        FilterChip(selected = kind == option, onClick = { kind = option }, label = { Text(kindLabel(option)) })
                    }
                }
                if (kind == LearnerKind.CHILD) Text(stringResource(R.string.learn_kind_child_hint), style = MaterialTheme.typography.bodySmall)
            } else {
                Text(kindLabel(existing.kind), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.learn_kind_fixed), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.learn_field_language), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ContentLanguage.entries.forEach { option ->
                    FilterChip(selected = language == option, onClick = { language = option }, label = { Text(languageLabel(option)) })
                }
            }
            Text(stringResource(R.string.learn_field_avatar), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LearnAvatar.entries.forEach { option ->
                    FilterChip(
                        selected = avatar == option,
                        onClick = { avatar = option },
                        label = { Text(avatarLabel(option)) },
                        leadingIcon = { LearnAvatarBadge(name, option, size = 24) },
                    )
                }
            }
            Button(
                enabled = name.isNotBlank(),
                onClick = { actions.onSaveProfile(editor.profileId, name, kind, level, language, avatar) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.action_save)) }
            if (existing != null) {
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.learn_profile_delete))
                }
            }
        }
    }
    if (confirmDelete && existing != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.learn_delete_profile_title)) },
            text = { Text(stringResource(R.string.learn_delete_profile_body, existing.name)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; actions.onDeleteProfile(existing.id) }) { Text(stringResource(R.string.action_delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnHome(
    profile: LearnProfileItem,
    actions: LearnActions,
    summary: StudySummary = StudySummary(),
    studyActions: StudyActions = StudyActions(),
) {
    var showCurriculum by rememberSaveable(profile.id) { mutableStateOf(false) }
    if (showCurriculum) {
        dev.pfongkye.ideas.learn.curriculum.ui.CurriculumRoute(profile.id, onBack = { showCurriculum = false })
        return
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.learn_home_title, profile.name)) }) }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LearnAvatarBadge(profile.name, profile.avatar, size = 56)
                Text(kindLabel(profile.kind), modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.titleSmall)
            }
            StudyHomeSection(summary, studyActions)
            OutlinedButton(onClick = actions.onSwitchProfile, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_home_switch))
            }
            OutlinedButton(onClick = actions.onAddSource, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_ingest_home_button))
            }
            OutlinedButton(onClick = { showCurriculum = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_curr_entry))
            }
            OutlinedButton(onClick = actions.onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_home_settings))
            }
        }
    }
}
