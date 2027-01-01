package dev.pfongkye.ideas.learn.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import dev.pfongkye.ideas.ai.openrouter.PriceFormat
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.ui.BrowserError
import dev.pfongkye.ideas.ui.BrowserState
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

/**
 * The OpenRouter model list for a Learn step. It reads the list at run time from the Learn cache (public, no key, no user
 * data; whether it may be fetched is decided by the module privacy value, see `LearnModelAccess`), so no model id is fixed
 * in code. Labels reuse the strings of the providers screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnModelBrowser(browser: BrowserState, cloud: CloudAllowed?, actions: LearnSettingsActions) {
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
                OutlinedTextField(
                    value = browser.query,
                    onValueChange = actions.onBrowserQuery,
                    label = { Text(stringResource(R.string.providers_browser_search)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { Text(stringResource(R.string.learn_browser_public_note), style = MaterialTheme.typography.bodySmall) }
            item { Status(browser, cloud, locale, actions) }
            items(browser.models, key = { it.id }) { model -> ModelRow(model, locale) { actions.onPickBrowserModel(model.id) } }
            if (browser.models.isEmpty() && !browser.loading && browser.error == null) {
                item { Text(stringResource(R.string.providers_browser_empty), style = MaterialTheme.typography.bodyMedium) }
            }
            item { Spacer(Modifier.height(12.dp)) }
        }
    }
}

@Composable
private fun Status(browser: BrowserState, cloud: CloudAllowed?, locale: Locale, actions: LearnSettingsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when {
            browser.loading -> Text(stringResource(R.string.providers_browser_loading), style = MaterialTheme.typography.bodySmall)
            browser.error == BrowserError.BLOCKED ->
                Text(stringResource(blockedText(cloud)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
        OutlinedButton(enabled = !browser.loading, onClick = actions.onBrowserRefresh) { Text(stringResource(R.string.providers_browser_refresh)) }
    }
}

/** The Learn reason, not the global-switch text of the providers screen: the module value decides here. */
private fun blockedText(cloud: CloudAllowed?): Int = when ((cloud as? CloudAllowed.No)?.reason) {
    CloudBlockReason.MODULE_ON_DEVICE_ONLY -> R.string.learn_browser_blocked_module
    CloudBlockReason.NEEDS_CONFIRMATION -> R.string.learn_browser_blocked_confirm
    else -> R.string.learn_browser_blocked_global
}

@Composable
private fun ModelRow(model: CloudModel, locale: Locale, onPick: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().selectable(selected = false, onClick = onPick, role = Role.Button)) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(model.name, style = MaterialTheme.typography.bodyMedium)
            Text(model.id, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(price(model, locale), style = MaterialTheme.typography.bodySmall)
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
private fun price(model: CloudModel, locale: Locale): String {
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
