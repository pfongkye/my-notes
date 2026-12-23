package dev.pfongkye.ideas.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ModelWarning
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.ProviderSupport
import dev.pfongkye.ideas.ai.RecommendReason
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import dev.pfongkye.ideas.ai.openrouter.PriceFormat
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProvidersScreen(state: ProvidersUiState, actions: ProvidersActions, pickersOpen: Boolean = false) {
    val browser = state.browser
    BackHandler(enabled = browser != null, onBack = actions.onBrowserClose)
    if (browser != null) {
        ModelBrowser(browser, actions)
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.providers_title)) },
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
            Text(stringResource(R.string.providers_intro), style = MaterialTheme.typography.bodyMedium)
            if (state.onDeviceOnly) {
                Text(stringResource(R.string.providers_on_device_only_note), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.settings_keys_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_keys_description), style = MaterialTheme.typography.bodySmall)
            Provider.entries.forEach { provider ->
                KeyCard(
                    provider = provider,
                    saved = state.keySaved[provider] == true,
                    testing = provider in state.keyTesting,
                    result = state.keyTest[provider],
                    actions = actions,
                )
            }
            OpenRouterPrivacyCard(state.denyDataCollection, actions.onDenyDataCollection)
            if (state.steps.isNotEmpty()) Text(stringResource(R.string.settings_ai_title), style = MaterialTheme.typography.titleMedium)
            state.steps.forEach { step -> StepCard(step, state.onDeviceOnly, actions, pickersOpen, state.embeddingProgress) }
            state.embeddingChoice?.let { EmbeddingChoiceDialog(it, actions) }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun KeyCard(provider: Provider, saved: Boolean, testing: Boolean, result: KeyTestResult?, actions: ProvidersActions) {
    // Never persisted by rememberSaveable and cleared after save, so a key is not kept in UI state.
    var input by remember(provider) { mutableStateOf("") }
    val context = LocalContext.current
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = input.isNotBlank(), onClick = {
                    actions.onSaveKey(provider, input)
                    input = ""
                }) { Text(stringResource(R.string.action_save)) }
                OutlinedButton(enabled = saved, onClick = { actions.onRemoveKey(provider) }) {
                    Text(stringResource(R.string.action_remove))
                }
                OutlinedButton(enabled = saved && !testing, onClick = { actions.onTestKey(provider) }) {
                    Text(stringResource(if (testing) R.string.providers_testing else R.string.providers_test_key))
                }
            }
            if (result != null) {
                Text(
                    result.text(context),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (result == KeyTestResult.Valid) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun OpenRouterPrivacyCard(deny: Boolean, onChange: (Boolean) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.providers_openrouter_title), style = MaterialTheme.typography.titleSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.providers_deny_data_title),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(end = 12.dp),
                )
                Switch(checked = deny, onCheckedChange = onChange)
            }
            Text(stringResource(R.string.providers_deny_data_description), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun capabilityTitle(capability: Capability): Int = when (capability) {
    Capability.SPEECH_TO_TEXT -> R.string.settings_capability_stt
    Capability.STRUCTURING -> R.string.settings_capability_structuring
    Capability.IMAGE_READING -> R.string.settings_capability_image_reading
    Capability.FORM_FILLING -> R.string.settings_capability_form_filling
    Capability.EMBEDDINGS -> R.string.settings_capability_embeddings
    Capability.ANSWERING -> R.string.settings_capability_answering
}

private fun capabilityDisclosure(capability: Capability): Int = when (capability) {
    Capability.SPEECH_TO_TEXT -> R.string.settings_disclosure_stt
    Capability.STRUCTURING -> R.string.settings_disclosure_structuring
    Capability.IMAGE_READING -> R.string.settings_disclosure_image_reading
    Capability.FORM_FILLING -> R.string.settings_disclosure_form_filling
    Capability.EMBEDDINGS -> R.string.settings_disclosure_embeddings
    Capability.ANSWERING -> R.string.settings_disclosure_answering
}

private fun warningText(warning: ModelWarning): Int = when (warning) {
    ModelWarning.NO_IMAGE_INPUT -> R.string.providers_warning_no_image
    ModelWarning.NOT_A_TEXT_MODEL -> R.string.providers_warning_not_text
    ModelWarning.NOT_A_SPEECH_MODEL -> R.string.providers_warning_not_speech
    ModelWarning.SPEECH_ONLY_MODEL -> R.string.providers_warning_speech_only
    ModelWarning.NOT_AN_EMBEDDING_MODEL -> R.string.providers_warning_not_embedding
}

private fun reasonText(reason: RecommendReason): Int = when (reason) {
    RecommendReason.BALANCED -> R.string.providers_reason_balanced
    RecommendReason.CHEAP -> R.string.providers_reason_cheap
    RecommendReason.BEST -> R.string.providers_reason_best
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepCard(step: StepProviderState, onDeviceOnly: Boolean, actions: ProvidersActions,
    startExpanded: Boolean = false,
    progress: dev.pfongkye.ideas.embedding.EmbeddingProgress = dev.pfongkye.ideas.embedding.EmbeddingProgress.Idle,
) {
    val capability = step.capability
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(capabilityTitle(capability)), style = MaterialTheme.typography.titleSmall)
            if (step.mode == ProcessingMode.ON_DEVICE) {
                Text(stringResource(R.string.providers_step_on_device), style = MaterialTheme.typography.bodySmall)
                if (step.needsChoice) Text(stringResource(choiceText(capability)), style = MaterialTheme.typography.bodySmall)
                if (capability == Capability.EMBEDDINGS) EmbeddingReview(step, actions, progress)
                return@Column
            }
            Text(stringResource(R.string.settings_provider_label), style = MaterialTheme.typography.labelMedium)
            FlowRow(modifier = Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Provider.entries.forEach { provider ->
                    ChoiceRow(
                        selected = step.provider == provider,
                        enabled = ProviderSupport.supports(provider, capability) || step.provider == provider,
                        label = stringResource(providerLabel(provider)),
                        onSelect = { actions.onProvider(capability, provider) },
                    )
                }
            }
            if (!step.supported) {
                Text(
                    stringResource(R.string.providers_not_available, stringResource(providerLabel(step.provider))),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                return@Column
            }
            ModelPicker(step, startExpanded, actions)
            if (step.needsChoice && capability == Capability.EMBEDDINGS) {
                Text(stringResource(R.string.providers_embeddings_choice), style = MaterialTheme.typography.bodySmall)
            }
            if (capability == Capability.EMBEDDINGS) EmbeddingReview(step, actions, progress)
            if (step.provider == Provider.OPENROUTER && capability != Capability.EMBEDDINGS) {
                OutlinedButton(onClick = { actions.onBrowse(capability) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.providers_browse))
                }
                if (onDeviceOnly) {
                    Text(stringResource(R.string.providers_on_device_only_note), style = MaterialTheme.typography.bodySmall)
                }
            }
            Text(stringResource(capabilityDisclosure(capability)), style = MaterialTheme.typography.bodySmall)
            if (step.provider == Provider.OPENROUTER) {
                Text(stringResource(R.string.providers_disclosure_openrouter), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun choiceText(capability: Capability): Int =
    if (capability == Capability.EMBEDDINGS) R.string.providers_embeddings_choice else R.string.providers_form_filling_choice

/** The way into the explicit choice dialog. Embedding never starts from here. */
@Composable
private fun EmbeddingReview(
    step: StepProviderState,
    actions: ProvidersActions,
    progress: dev.pfongkye.ideas.embedding.EmbeddingProgress,
) {
    when (progress) {
        is dev.pfongkye.ideas.embedding.EmbeddingProgress.Running -> {
            Text(
                stringResource(R.string.providers_embeddings_progress, progress.done, progress.total),
                style = MaterialTheme.typography.bodySmall,
            )
            if (progress.total > 0) {
                LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        dev.pfongkye.ideas.embedding.EmbeddingProgress.Waiting ->
            Text(stringResource(R.string.providers_embeddings_waiting), style = MaterialTheme.typography.bodySmall)
        dev.pfongkye.ideas.embedding.EmbeddingProgress.Idle -> {}
    }
    if (!step.needsChoice) Text(stringResource(R.string.providers_embeddings_confirmed), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = actions.onEmbeddingReview, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.providers_embeddings_review))
    }
}

/**
 * The explicit choice before the first embedding run. Shows the number of cards, the approximate tokens and, for the
 * cloud, who gets the text and an estimated cost. Confirming records the choice and starts nothing.
 */
@Composable
internal fun EmbeddingChoiceDialog(choice: EmbeddingChoiceState, actions: ProvidersActions) {
    val locale = LocalConfiguration.current.locales[0]
    val estimate = choice.estimate
    AlertDialog(
        onDismissRequest = actions.onEmbeddingDismiss,
        title = { Text(stringResource(R.string.embedding_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (estimate == null) {
                    Text(stringResource(R.string.embedding_dialog_counting), style = MaterialTheme.typography.bodyMedium)
                } else if (estimate.cards == 0) {
                    Text(stringResource(R.string.embedding_dialog_empty), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        pluralStringResource(
                            R.plurals.embedding_dialog_cards,
                            estimate.cards,
                            estimate.cards,
                            NumberFormat.getIntegerInstance(locale).format(estimate.approxTokens),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (choice.onDevice) {
                    Text(stringResource(R.string.embedding_dialog_device), style = MaterialTheme.typography.bodyMedium)
                    if (!choice.modelInstalled) {
                        Text(stringResource(R.string.embedding_dialog_device_missing), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(stringResource(R.string.embedding_dialog_cost_device), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(
                        stringResource(R.string.embedding_dialog_cloud, stringResource(providerLabel(choice.provider)), choice.model),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (estimate != null && estimate.cards > 0) Text(costText(estimate.costUsd, locale), style = MaterialTheme.typography.bodyMedium)
                    when (choice.block) {
                        EmbeddingBlock.PRIVACY_SWITCH -> Text(
                            stringResource(R.string.embedding_dialog_blocked_privacy),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        EmbeddingBlock.MISSING_KEY -> Text(
                            stringResource(R.string.embedding_dialog_blocked_key, stringResource(providerLabel(choice.provider))),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        null -> Unit
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = estimate != null && choice.block == null, onClick = actions.onEmbeddingConfirm) {
                Text(stringResource(R.string.embedding_dialog_confirm))
            }
        },
        dismissButton = { TextButton(onClick = actions.onEmbeddingDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun costText(costUsd: Double?, locale: java.util.Locale): String {
    if (costUsd == null) return stringResource(R.string.embedding_dialog_cost_unknown)
    val format = NumberFormat.getCurrencyInstance(locale).apply { currency = java.util.Currency.getInstance("USD") }
    return if (costUsd < SMALLEST_COST) {
        stringResource(R.string.embedding_dialog_cost_small, format.format(SMALLEST_COST))
    } else {
        stringResource(R.string.embedding_dialog_cost, format.format(costUsd))
    }
}

private const val SMALLEST_COST = 0.01

@Composable
private fun ModelPicker(step: StepProviderState, startExpanded: Boolean, actions: ProvidersActions) {
    val capability = step.capability
    var expanded by remember(capability, step.provider) { mutableStateOf(startExpanded) }
    var typed by remember(capability, step.provider, step.model) { mutableStateOf(step.model) }
    Text(
        stringResource(R.string.providers_model_current, step.model),
        style = MaterialTheme.typography.bodyMedium,
    )
    step.warning?.let {
        Text(stringResource(warningText(it)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
    OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(if (expanded) R.string.action_close else R.string.providers_choose_model))
    }
    if (expanded) {
        val recommended = step.options.filter { it.reason != null }
        val others = step.options.filter { it.reason == null }
        Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
            recommended.forEach { option ->
                val reason = option.reason!!
                PickerRow(
                    selected = step.model == option.id,
                    name = option.name,
                    detail = option.id,
                    tag = stringResource(R.string.providers_recommended_with_reason, stringResource(reasonText(reason))),
                    onSelect = { actions.onModel(capability, option.id) },
                )
            }
            if (others.isNotEmpty()) {
                Text(stringResource(R.string.providers_other_models), style = MaterialTheme.typography.labelMedium)
                others.forEach { option ->
                    PickerRow(
                        selected = step.model == option.id,
                        name = option.name,
                        detail = null,
                        tag = null,
                        onSelect = { actions.onModel(capability, option.id) },
                    )
                }
            }
        }
        OutlinedTextField(
            value = typed,
            onValueChange = {
                typed = it
                actions.onModel(capability, it)
            },
            label = { Text(stringResource(R.string.providers_custom_model)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    TextButton(onClick = { actions.onResetModel(capability) }) { Text(stringResource(R.string.action_reset)) }
}

@Composable
private fun PickerRow(selected: Boolean, name: String, detail: String?, tag: String?, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            if (tag != null) Text(tag, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (detail != null) Text(detail, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelBrowser(browser: BrowserState, actions: ProvidersActions) {
    val locale = LocalConfiguration.current.locales[0]
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.providers_browser_title)) },
                navigationIcon = { TextButton(onClick = actions.onBrowserClose) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(stringResource(capabilityTitle(browser.capability)), style = MaterialTheme.typography.titleSmall)
            }
            item {
                OutlinedTextField(
                    value = browser.query,
                    onValueChange = actions.onBrowserQuery,
                    label = { Text(stringResource(R.string.providers_browser_search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { BrowserStatus(browser, locale, actions) }
            items(browser.models, key = { it.id }) { model -> BrowserRow(model, locale) { actions.onModel(browser.capability, model.id); actions.onBrowserClose() } }
            if (browser.models.isEmpty() && !browser.loading && browser.error == null) {
                item { Text(stringResource(R.string.providers_browser_empty), style = MaterialTheme.typography.bodyMedium) }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BrowserStatus(browser: BrowserState, locale: java.util.Locale, actions: ProvidersActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            browser.loading -> Text(stringResource(R.string.providers_browser_loading), style = MaterialTheme.typography.bodySmall)
            browser.error == BrowserError.BLOCKED ->
                Text(stringResource(R.string.providers_browser_blocked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            browser.error != null ->
                Text(stringResource(R.string.providers_browser_error), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else -> {
                Text(stringResource(R.string.providers_browser_count, browser.total), style = MaterialTheme.typography.bodySmall)
                browser.fetchedAtMillis?.let {
                    val stamp = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale).format(Date(it))
                    Text(stringResource(R.string.providers_browser_updated, stamp), style = MaterialTheme.typography.bodySmall)
                }
                if (browser.refreshFailed) {
                    Text(stringResource(R.string.providers_browser_refresh_failed), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                } else if (browser.fromCache) {
                    Text(stringResource(R.string.providers_browser_cached), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        OutlinedButton(enabled = !browser.loading, onClick = actions.onBrowserRefresh) {
            Text(stringResource(R.string.providers_browser_refresh))
        }
    }
}

@Composable
private fun BrowserRow(model: CloudModel, locale: java.util.Locale, onPick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().selectable(selected = false, onClick = onPick, role = Role.Button)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.name, style = MaterialTheme.typography.bodyMedium)
            Text(model.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(priceText(model, locale), style = MaterialTheme.typography.bodySmall)
            model.contextLength?.let {
                Text(
                    stringResource(R.string.providers_browser_context, NumberFormat.getIntegerInstance(locale).format(it)),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun priceText(model: CloudModel, locale: java.util.Locale): String {
    if (PriceFormat.isFree(model)) return stringResource(R.string.providers_browser_free)
    val input = PriceFormat.perMillion(model.promptPrice, locale)
    val output = PriceFormat.perMillion(model.completionPrice, locale)
    return when {
        input == null && output == null -> stringResource(R.string.providers_browser_price_unknown)
        output == null || output == input -> stringResource(R.string.providers_browser_price_one, input ?: output!!)
        input == null -> stringResource(R.string.providers_browser_price_one, output)
        else -> stringResource(R.string.providers_browser_price, input, output)
    }
}
