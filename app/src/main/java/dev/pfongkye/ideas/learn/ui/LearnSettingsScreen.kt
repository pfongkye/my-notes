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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.learn.settings.GeneratedCardsReview
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.ui.providerLabel
import dev.pfongkye.ideas.ui.text

/** Settings > Modules > Learn. Separate from the settings of Notes, Forms and Expenses (R25.2). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LearnSettingsScreen(state: LearnState, actions: LearnSettingsActions) {
    state.browser?.let { browser ->
        LearnModelBrowser(browser, state.settings?.cloud, actions)
        return
    }
    val editable = state.settings
    if (state.editingDefaults && editable != null) {
        LearnDefaultsEditScreen(
            kind = state.active?.kind ?: LearnerKind.ADULT,
            current = editable.defaults,
            denied = state.defaultsDenied,
            onSave = actions.onSaveDefaults,
            onReset = actions.onResetDefaults,
            onClose = actions.onCloseDefaults,
        )
        return
    }
    var confirmDeleteAll by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.learn_settings_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.learn_settings_intro), style = MaterialTheme.typography.bodyMedium)
            if (state.profiles.isNotEmpty()) {
                Text(stringResource(R.string.learn_settings_profile), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.profiles.forEach { profile ->
                        FilterChip(
                            selected = profile.id == state.activeId,
                            onClick = { actions.onSelectProfile(profile.id) },
                            label = { Text(profile.name) },
                            leadingIcon = { LearnAvatarBadge(profile.name, profile.avatar, size = 24) },
                        )
                    }
                }
            }
            val settings = state.settings
            if (settings == null) {
                Text(stringResource(R.string.learn_settings_no_profile), style = MaterialTheme.typography.bodyMedium)
            } else {
                PrivacyCard(settings, actions)
                Text(stringResource(R.string.learn_steps_title), style = MaterialTheme.typography.titleMedium)
                settings.steps.forEach { StepCard(it, actions) }
            }
            KeysSection(state, actions)
            settings?.let { DefaultsCard(it.defaults, state.active?.kind ?: LearnerKind.ADULT, actions.onEditDefaults) }
            OutlinedButton(onClick = { confirmDeleteAll = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_delete_all_button))
            }
            if (state.dataDeleted) Text(stringResource(R.string.learn_delete_all_done), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(12.dp))
        }
    }
    if (confirmDeleteAll) {
        LearnDeleteAllDialog(onConfirm = { confirmDeleteAll = false; actions.onDeleteAll() }, onDismiss = { confirmDeleteAll = false })
    }
    if (state.confirmAllowCloud) LearnAllowCloudDialog(actions.onConfirmAllowCloud, actions.onDismissAllowCloud)
    state.firstUse?.let { LearnFirstUseDialog(it, actions.onConfirmFirstUse, actions.onDismissFirstUse) }
}

@Composable
private fun privacyLabel(value: ModulePrivacy) = stringResource(
    when (value) {
        ModulePrivacy.FOLLOW -> R.string.learn_privacy_follow
        ModulePrivacy.ON_DEVICE_ONLY -> R.string.learn_privacy_on_device
        ModulePrivacy.ALLOW_CLOUD -> R.string.learn_privacy_allow_cloud
    },
)

@Composable
private fun PrivacyCard(settings: LearnSettingsUi, actions: LearnSettingsActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.learn_privacy_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.learn_privacy_intro), style = MaterialTheme.typography.bodySmall)
            Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
                ModulePrivacy.entries.forEach { value ->
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = settings.privacy == value,
                            onClick = { actions.onPrivacy(value) },
                            role = Role.RadioButton,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = settings.privacy == value, onClick = null)
                        Text(privacyLabel(value), modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Text(
                stringResource(if (settings.globalOnDeviceOnly) R.string.learn_privacy_global_on else R.string.learn_privacy_global_off),
                style = MaterialTheme.typography.labelMedium,
            )
            val effect = when (val cloud = settings.cloud) {
                CloudAllowed.Yes -> R.string.learn_privacy_now_yes
                is CloudAllowed.No -> when (cloud.reason) {
                    CloudBlockReason.GLOBAL_SWITCH -> R.string.learn_privacy_now_global
                    CloudBlockReason.MODULE_ON_DEVICE_ONLY -> R.string.learn_privacy_now_module
                    CloudBlockReason.NEEDS_CONFIRMATION -> R.string.learn_privacy_now_confirm
                }
            }
            Text(stringResource(effect), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}

@Composable
internal fun stepTitle(step: LearnStep) = stringResource(
    when (step) {
        LearnStep.CARD_GENERATION -> R.string.learn_step_card_generation
        LearnStep.DOCUMENT_READING -> R.string.learn_step_document_reading
        LearnStep.GRADING -> R.string.learn_step_grading
        LearnStep.TREE_SCAFFOLDING -> R.string.learn_step_tree_scaffolding
        LearnStep.TUTOR -> R.string.learn_step_tutor
        LearnStep.TRANSLATION -> R.string.learn_step_translation
        LearnStep.EMBEDDINGS -> R.string.learn_step_embeddings
    },
)

@Composable
private fun providerChoiceLabel(provider: LearnProvider) = when (provider) {
    LearnProvider.OFF -> stringResource(R.string.learn_provider_off)
    LearnProvider.ON_DEVICE -> stringResource(R.string.learn_provider_on_device)
    else -> stringResource(providerLabel(provider.cloud!!))
}

@Composable
private fun statusText(status: LearnAiDecision) = stringResource(
    when (status) {
        LearnAiDecision.UseDevice -> R.string.learn_status_device
        is LearnAiDecision.UseCloud -> R.string.learn_status_ready
        is LearnAiDecision.NeedsFirstUse -> R.string.learn_status_first_use
        is LearnAiDecision.Blocked -> when (status.reason) {
            LearnBlock.NO_PROFILE -> R.string.learn_status_no_profile
            LearnBlock.STEP_OFF -> R.string.learn_status_off
            LearnBlock.GLOBAL_SWITCH -> R.string.learn_status_global
            LearnBlock.MODULE_ON_DEVICE_ONLY -> R.string.learn_status_module
            LearnBlock.NEEDS_CONFIRMATION -> R.string.learn_status_confirm
            LearnBlock.MISSING_KEY -> R.string.learn_status_no_key
            LearnBlock.MISSING_MODEL -> R.string.learn_status_no_model
        }
    },
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepCard(step: LearnStepUi, actions: LearnSettingsActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stepTitle(step.step), style = MaterialTheme.typography.titleSmall)
            val blocked = step.status is LearnAiDecision.Blocked
            Text(
                statusText(step.status),
                style = MaterialTheme.typography.bodySmall,
                color = if (blocked) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            if (step.status is LearnAiDecision.NeedsFirstUse) {
                TextButton(onClick = { actions.onReviewFirstUse(step.step) }) { Text(stringResource(R.string.learn_status_review)) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LearnProvider.entries.filter { it != LearnProvider.OFF || step.step.canBeOff }.forEach { option ->
                    FilterChip(
                        selected = step.provider == option,
                        onClick = { actions.onStepProvider(step.step, option) },
                        label = { Text(providerChoiceLabel(option)) },
                    )
                }
            }
            when (step.provider) {
                LearnProvider.OFF -> Text(stringResource(R.string.learn_step_off_note), style = MaterialTheme.typography.bodySmall)
                LearnProvider.ON_DEVICE -> Text(stringResource(R.string.learn_step_on_device_note), style = MaterialTheme.typography.bodySmall)
                else -> ModelPicker(step, actions)
            }
        }
    }
}

@Composable
private fun ModelPicker(step: LearnStepUi, actions: LearnSettingsActions) {
    var typed by remember(step.step, step.provider, step.model) { mutableStateOf(step.model) }
    Text(
        if (step.model.isBlank()) stringResource(R.string.learn_step_model_none) else stringResource(R.string.learn_step_model_current, step.model),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (step.recommended.isNotEmpty()) {
        Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            step.recommended.forEach { id ->
                Row(
                    modifier = Modifier.fillMaxWidth().selectable(
                        selected = step.model == id,
                        onClick = { actions.onStepModel(step.step, id) },
                        role = Role.RadioButton,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = step.model == id, onClick = null)
                    Column(modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
                        Text(id, style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.learn_step_recommended), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
    OutlinedTextField(
        value = typed,
        onValueChange = {
            typed = it
            actions.onStepModel(step.step, it)
        },
        label = { Text(stringResource(R.string.learn_step_custom_model)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    if (step.provider == LearnProvider.OPENROUTER) {
        OutlinedButton(onClick = { actions.onBrowse(step.step) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.learn_step_browse))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeysSection(state: LearnState, actions: LearnSettingsActions) {
    Text(stringResource(R.string.learn_keys_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.learn_keys_intro), style = MaterialTheme.typography.bodySmall)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = actions.onCopyKeys, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.learn_keys_copy))
            }
            Text(stringResource(R.string.learn_keys_copy_hint), style = MaterialTheme.typography.bodySmall)
            state.copiedKeys?.let { Text(stringResource(R.string.learn_keys_copied, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
        }
    }
    Provider.entries.forEach { provider ->
        LearnKeyCard(
            provider = provider,
            saved = state.keySaved[provider] == true,
            testing = provider in state.keyTesting,
            result = state.keyTest[provider],
            cloud = state.settings?.cloud,
            canTest = state.activeId != null,
            actions = actions,
        )
    }
}

/** The Learn reason, not the global-switch text of Notes: the module value decides here. */
private fun keyTestBlockedText(cloud: CloudAllowed?): Int = when ((cloud as? CloudAllowed.No)?.reason) {
    CloudBlockReason.MODULE_ON_DEVICE_ONLY -> R.string.learn_key_test_blocked_module
    CloudBlockReason.NEEDS_CONFIRMATION -> R.string.learn_key_test_blocked_confirm
    else -> R.string.learn_key_test_blocked_global
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LearnKeyCard(
    provider: Provider, saved: Boolean, testing: Boolean, result: KeyTestResult?, cloud: CloudAllowed?, canTest: Boolean,
    actions: LearnSettingsActions,
) {
    // Never persisted by rememberSaveable and cleared after save, so a key is not kept in UI state.
    var input by remember(provider) { mutableStateOf("") }
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(providerLabel(provider)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(
                    stringResource(if (saved) R.string.settings_key_saved else R.string.settings_key_none),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (saved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.settings_key_field_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = input.isNotBlank(), onClick = { actions.onSaveKey(provider, input); input = "" }) {
                    Text(stringResource(R.string.action_save))
                }
                OutlinedButton(enabled = saved, onClick = { actions.onRemoveKey(provider) }) { Text(stringResource(R.string.action_remove)) }
                OutlinedButton(enabled = saved && canTest && !testing, onClick = { actions.onTestKey(provider) }) {
                    Text(stringResource(if (testing) R.string.providers_testing else R.string.providers_test_key))
                }
            }
            if (result != null) {
                Text(
                    if (result == KeyTestResult.Blocked) stringResource(keyTestBlockedText(cloud)) else result.text(context),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result == KeyTestResult.Valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun DefaultsCard(defaults: LearningDefaults, kind: LearnerKind, onEdit: () -> Unit) {
    val yes = stringResource(R.string.learn_value_on)
    val no = stringResource(R.string.learn_value_off)
    Text(stringResource(R.string.learn_defaults_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.learn_defaults_intro), style = MaterialTheme.typography.bodySmall)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            DefaultRow(R.string.learn_default_retention, stringResource(R.string.learn_value_percent, defaults.targetRetentionPercent))
            DefaultRow(R.string.learn_default_new_cards, stringResource(R.string.learn_value_count, defaults.newCardsPerDay))
            DefaultRow(R.string.learn_default_reviews, stringResource(R.string.learn_value_count, defaults.maxReviewsPerDay))
            DefaultRow(R.string.learn_default_session, stringResource(R.string.learn_value_minutes, defaults.sessionMinutes))
            DefaultRow(
                R.string.learn_default_interleaving,
                if (defaults.interleavingEnabled) stringResource(R.string.learn_value_count, defaults.interleavingMix) else no,
            )
            DefaultRow(R.string.learn_default_quiz, stringResource(R.string.learn_value_count, defaults.quizSize))
            DefaultRow(R.string.learn_default_difficulty, if (defaults.difficultyAuto) stringResource(R.string.learn_value_auto) else stringResource(R.string.learn_value_level, defaults.fixedDifficultyLevel))
            DefaultRow(R.string.learn_default_hard_first, if (defaults.hardFirst) yes else no)
            DefaultRow(
                R.string.learn_default_generated,
                stringResource(
                    if (defaults.generatedCardsReview == GeneratedCardsReview.PARENT) R.string.learn_value_review_parent else R.string.learn_value_review_owner,
                ),
            )
            DefaultRow(R.string.learn_default_reminders, if (defaults.remindersEnabled) yes else no)
            DefaultRow(R.string.learn_default_freeze, stringResource(R.string.learn_value_per_week, defaults.streakFreezePerWeek))
            if (kind == LearnerKind.CHILD) {
                DefaultRow(R.string.learn_default_simpler, if (defaults.simplerExplanations) yes else no)
                DefaultRow(
                    R.string.learn_default_url,
                    stringResource(if (defaults.urlImportAllowed) R.string.learn_value_allowed else R.string.learn_value_blocked),
                )
            }
            DefaultRow(
                R.string.learn_default_cap,
                if (defaults.dailyTimeCapMinutes == 0) stringResource(R.string.learn_value_none) else stringResource(R.string.learn_value_minutes, defaults.dailyTimeCapMinutes),
            )
            OutlinedButton(onClick = onEdit) { Text(stringResource(R.string.learn_defaults_edit)) }
        }
    }
}

@Composable
private fun DefaultRow(label: Int, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 12.dp))
    }
}
