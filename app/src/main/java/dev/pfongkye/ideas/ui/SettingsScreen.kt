package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.ondevice.ImageSizing
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.LanguageChoice

/** Everything the settings screen can change, so the composable stays free of view models. */
class SettingsActions(
    val onBack: () -> Unit,
    val onOpenModels: () -> Unit,
    val onOpenModules: () -> Unit,
    val onOnDeviceOnly: (Boolean) -> Unit,
    val onMode: (Capability, ProcessingMode) -> Unit,
    val onProvider: (Capability, Provider) -> Unit,
    val onModel: (Capability, String) -> Unit,
    val onResetModel: (Capability) -> Unit,
    val onSaveKey: (Provider, String) -> Unit,
    val onRemoveKey: (Provider) -> Unit,
    val onHeadsetChange: (Boolean) -> Unit,
    val onAppLanguage: (LanguageChoice) -> Unit,
    val onSpeechLanguage: (LanguageChoice) -> Unit,
    val onImageModel: (String?) -> Unit = {},
    val onPdfPages: (Int) -> Unit = {},
    val onOpenBackup: () -> Unit = {},
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    headsetEnabled: Boolean,
    headsetLastKey: String?,
    appLanguage: LanguageChoice,
    speechLanguage: LanguageChoice,
    actions: SettingsActions,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.settings_ai_title), style = MaterialTheme.typography.titleMedium)
            PrivacyCard(state.onDeviceOnly, actions.onOnDeviceOnly)
            Capability.entries.forEach { capability ->
                CapabilityCard(capability, state.of(capability), state, actions)
            }
            OutlinedButton(onClick = actions.onOpenModels, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_open_models))
            }
            Text(stringResource(R.string.settings_keys_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_keys_description), style = MaterialTheme.typography.bodySmall)
            Provider.entries.forEach { provider ->
                KeyCard(provider, state.keySaved[provider] == true, actions.onSaveKey, actions.onRemoveKey)
            }
            OutlinedButton(onClick = actions.onOpenModules, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_open_modules))
            }
            OutlinedButton(onClick = actions.onOpenBackup, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.settings_open_backup))
            }
            Text(stringResource(R.string.settings_device_title), style = MaterialTheme.typography.titleMedium)
            HeadsetTriggerCard(headsetEnabled, headsetLastKey, actions.onHeadsetChange)
            LanguageCard(appLanguage, speechLanguage, actions.onAppLanguage, actions.onSpeechLanguage)
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PrivacyCard(onDeviceOnly: Boolean, onChange: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_on_device_only_title), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.settings_on_device_only_description), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = onDeviceOnly, onCheckedChange = onChange)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CapabilityCard(
    capability: Capability,
    state: CapabilityState,
    ui: SettingsUiState,
    actions: SettingsActions,
) {
    val resetCount = ui.resetCount
    val onDeviceReady = ui.onDeviceReady(capability)
    val onDevice = state.mode == ProcessingMode.ON_DEVICE
    val title = when (capability) {
        Capability.SPEECH_TO_TEXT -> R.string.settings_capability_stt
        Capability.STRUCTURING -> R.string.settings_capability_structuring
        Capability.IMAGE_READING -> R.string.settings_capability_image_reading
    }
    val disclosure = when (capability) {
        Capability.SPEECH_TO_TEXT -> R.string.settings_disclosure_stt
        Capability.STRUCTURING -> R.string.settings_disclosure_structuring
        Capability.IMAGE_READING -> R.string.settings_disclosure_image_reading
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            ChoiceRow(
                selected = state.mode == ProcessingMode.CLOUD,
                enabled = true,
                label = stringResource(R.string.settings_mode_cloud),
                onSelect = { actions.onMode(capability, ProcessingMode.CLOUD) },
            )
            ChoiceRow(
                selected = state.mode == ProcessingMode.ON_DEVICE,
                enabled = true,
                label = stringResource(R.string.settings_mode_on_device),
                onSelect = { actions.onMode(capability, ProcessingMode.ON_DEVICE) },
            )
            if (onDevice) {
                OnDeviceNote(capability, onDeviceReady, actions.onOpenModels)
                if (capability == Capability.IMAGE_READING && onDeviceReady) {
                    ImageModelChoice(ui, actions.onImageModel)
                    PdfPagesChoice(ui.pdfPages, actions.onPdfPages)
                }
                return@Column
            }
            Text(stringResource(R.string.settings_provider_label), style = MaterialTheme.typography.labelMedium)
            FlowRow(modifier = Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Provider.entries.forEach { provider ->
                    ChoiceRow(
                        selected = state.provider == provider,
                        enabled = true,
                        label = stringResource(providerLabel(provider)),
                        onSelect = { actions.onProvider(capability, provider) },
                    )
                }
            }
            var model by remember(capability, state.provider, state.model, resetCount) { mutableStateOf(state.model) }
            OutlinedTextField(
                value = model,
                onValueChange = {
                    model = it
                    actions.onModel(capability, it)
                },
                label = { Text(stringResource(R.string.settings_model_label)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = { actions.onResetModel(capability) }) { Text(stringResource(R.string.action_reset)) }
            Text(stringResource(disclosure), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Says whether the on-device step can run and what leaves the device. A missing model is never replaced by the cloud. */
@Composable
private fun OnDeviceNote(capability: Capability, ready: Boolean, onOpenModels: () -> Unit) {
    val note = when (capability) {
        Capability.SPEECH_TO_TEXT -> if (ready) R.string.settings_on_device_stt_ready else R.string.settings_on_device_stt_missing
        Capability.STRUCTURING -> if (ready) R.string.settings_on_device_structuring_ready else R.string.settings_on_device_structuring_missing
        Capability.IMAGE_READING -> if (ready) R.string.settings_on_device_image_ready else R.string.settings_on_device_image_missing
    }
    Text(
        stringResource(note),
        style = MaterialTheme.typography.bodySmall,
    )
    if (!ready) {
        OutlinedButton(onClick = onOpenModels, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.settings_open_models))
        }
    }
}

/** "Automatique" or one installed vision-capable model for on-device image reading. */
@Composable
private fun ImageModelChoice(ui: SettingsUiState, onChange: (String?) -> Unit) {
    Text(stringResource(R.string.settings_image_model_label), style = MaterialTheme.typography.labelMedium)
    Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
        ChoiceRow(
            selected = ui.imageModelChoice == null,
            enabled = true,
            label = stringResource(R.string.settings_image_model_auto),
            onSelect = { onChange(null) },
        )
        ui.imageModels.forEach { option ->
            ChoiceRow(
                selected = ui.imageModelChoice == option.id,
                enabled = true,
                label = option.name,
                onSelect = { onChange(option.id) },
            )
        }
    }
    Text(stringResource(R.string.settings_image_model_hint), style = MaterialTheme.typography.bodySmall)
}

/** How many PDF pages are read on the phone: each page costs one model call. */
@Composable
private fun PdfPagesChoice(selected: Int, onChange: (Int) -> Unit) {
    Text(stringResource(R.string.settings_pdf_pages_label), style = MaterialTheme.typography.labelMedium)
    FlowRow(modifier = Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        ImageSizing.PDF_PAGE_CHOICES.forEach { pages ->
            ChoiceRow(selected = selected == pages, enabled = true, label = pages.toString(), onSelect = { onChange(pages) })
        }
    }
    Text(stringResource(R.string.settings_pdf_pages_hint), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun ChoiceRow(selected: Boolean, enabled: Boolean, label: String, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.selectable(selected = selected, enabled = enabled, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp),
        )
    }
}

private fun providerLabel(provider: Provider): Int = when (provider) {
    Provider.GEMINI -> R.string.provider_gemini
    Provider.OPENAI -> R.string.provider_openai
    Provider.OPENROUTER -> R.string.provider_openrouter
}

@Composable
private fun KeyCard(
    provider: Provider,
    saved: Boolean,
    onSave: (Provider, String) -> Unit,
    onRemove: (Provider) -> Unit,
) {
    // Never persisted by rememberSaveable and cleared after save, so a key is not kept in UI state.
    var input by remember(provider) { mutableStateOf("") }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(providerLabel(provider)),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = input.isNotBlank(), onClick = {
                    onSave(provider, input)
                    input = ""
                }) { Text(stringResource(R.string.action_save)) }
                OutlinedButton(enabled = saved, onClick = { onRemove(provider) }) {
                    Text(stringResource(R.string.action_remove))
                }
            }
        }
    }
}

@Composable
internal fun HeadsetTriggerCard(enabled: Boolean, lastKey: String?, onChange: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.headset_title), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.headset_description), style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = enabled, onCheckedChange = onChange)
            }
            Text(
                stringResource(R.string.headset_last_event, lastKey ?: stringResource(R.string.headset_none_yet)),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
internal fun LanguageCard(
    appLanguage: LanguageChoice,
    speechLanguage: LanguageChoice,
    onAppLanguage: (LanguageChoice) -> Unit,
    onSpeechLanguage: (LanguageChoice) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            LanguageSelector(stringResource(R.string.language_app_title), appLanguage, onAppLanguage)
            LanguageSelector(stringResource(R.string.language_speech_title), speechLanguage, onSpeechLanguage)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageSelector(title: String, selected: LanguageChoice, onSelect: (LanguageChoice) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleSmall)
    FlowRow(modifier = Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        LanguageChoice.entries.forEach { choice ->
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .selectable(selected = choice == selected, onClick = { onSelect(choice) }, role = Role.RadioButton),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = choice == selected, onClick = null)
                Text(
                    stringResource(
                        when (choice) {
                            LanguageChoice.AUTO -> R.string.language_auto
                            LanguageChoice.EN -> R.string.language_english
                            LanguageChoice.FR -> R.string.language_french
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 4.dp),
                )
            }
        }
    }
}
