package dev.pfongkye.ideas.ui

import android.Manifest
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.bank.Aspsp
import dev.pfongkye.ideas.expenses.bank.BankFailure
import dev.pfongkye.ideas.expenses.bank.BankMessage
import dev.pfongkye.ideas.expenses.bank.BankRedirect
import dev.pfongkye.ideas.expenses.bank.BankSyncController
import dev.pfongkye.ideas.expenses.bank.BankSyncPolicy
import dev.pfongkye.ideas.expenses.bank.BankSyncUiState
import dev.pfongkye.ideas.expenses.bank.ConsentStatus
import dev.pfongkye.ideas.expenses.bank.StoredAccount
import java.text.DateFormat
import java.util.Date

/** What the screen can ask for. Plain lambdas, so the screen can be shown without a view model. */
class BankSyncActions(
    val onBack: () -> Unit = {},
    val onGenerateKey: () -> Unit = {},
    val onSaveApplicationId: (String) -> Unit = {},
    val onLoadBanks: () -> Unit = {},
    val onConnect: (Aspsp) -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onLoginClosed: () -> Unit = {},
    val onCancelLogin: () -> Unit = {},
    val onFinishLogin: (String) -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onDisconnect: () -> Unit = {},
    val onSetPeriodic: (Boolean) -> Unit = {},
    val onSetPerDay: (Int) -> Unit = {},
    val onDismissMessage: () -> Unit = {},
)

/** Expenses > Bank sync. Wires [BankSyncScreen] to the sharing, file and permission launchers and the view model. */
@Composable
fun BankSyncRoute(onBack: () -> Unit) {
    val viewModel: BankSyncViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { viewModel.refresh() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    BankSyncScreen(
        state,
        BankSyncActions(
            onBack = onBack,
            onGenerateKey = viewModel::generateKey,
            onSaveApplicationId = viewModel::saveApplicationId,
            onLoadBanks = viewModel::loadBanks,
            onConnect = viewModel::connect,
            onReconnect = viewModel::reconnect,
            onLoginClosed = viewModel::loginPageClosed,
            onCancelLogin = viewModel::cancelLogin,
            onFinishLogin = viewModel::finishLogin,
            onSyncNow = viewModel::syncNow,
            onDisconnect = viewModel::disconnect,
            onSetPeriodic = { on ->
                // The notification about new movements needs the permission; the sync itself works without it.
                if (on && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.setPeriodic(on)
            },
            onSetPerDay = viewModel::setPerDay,
            onDismissMessage = viewModel::dismissMessage,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BankSyncScreen(state: BankSyncUiState, actions: BankSyncActions) {
    // The login page replaces the screen, so the strong authentication has the whole window.
    val loginUrl = state.loginUrl
    var openInBrowser by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(loginUrl, openInBrowser) {
        if (loginUrl != null && openInBrowser) {
            openInBrowser = false
            // The browser ends on a connection error page at localhost: the user copies that address into the paste field.
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, loginUrl.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: android.content.ActivityNotFoundException) {
                // No browser installed: the login page cannot open, the user can retry with the in-app page.
            }
            actions.onLoginClosed()
        }
    }
    // A connection that failed before it had a page leaves nothing to open: forget the browser choice.
    LaunchedEffect(state.busy) { if (!state.busy && loginUrl == null) openInBrowser = false }
    if (loginUrl != null && !openInBrowser) {
        BackHandler { actions.onLoginClosed() }
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(R.string.bank_login_title)) },
                    navigationIcon = { TextButton(onClick = actions.onLoginClosed) { Text(stringResource(R.string.action_back)) } },
                )
            },
        ) { padding ->
            BankLoginWebView(loginUrl, onCallback = actions.onFinishLogin, onCrashed = actions.onLoginClosed, modifier = Modifier.padding(padding).fillMaxSize())
        }
        return
    }
    BackHandler(onBack = actions.onBack)
    var disconnecting by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.bank_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.message?.let { MessageCard(it, actions.onDismissMessage) }
            if (state.busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            if (state.connected) {
                ConnectedSection(state, actions, onDisconnect = { disconnecting = true })
            }
            SetupSection(state, actions, onBrowser = { openInBrowser = true })
            if (state.awaitingRedirect) PasteSection(actions)
        }
    }
    if (disconnecting) {
        AlertDialog(
            onDismissRequest = { disconnecting = false },
            title = { Text(stringResource(R.string.bank_disconnect_title)) },
            text = { Text(stringResource(R.string.bank_disconnect_message)) },
            confirmButton = {
                TextButton(onClick = { disconnecting = false; actions.onDisconnect() }) { Text(stringResource(R.string.bank_disconnect)) }
            },
            dismissButton = { TextButton(onClick = { disconnecting = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun MessageCard(message: BankMessage, onDismiss: () -> Unit) {
    val error = message is BankMessage.Failed || message is BankMessage.Denied || message is BankMessage.InvalidAddress
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(bankMessageText(message), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }
        }
    }
}

@Composable
internal fun bankMessageText(message: BankMessage): String = when (message) {
    is BankMessage.Connected -> stringResource(R.string.bank_msg_connected, message.accounts)
    BankMessage.Denied -> stringResource(R.string.bank_msg_denied)
    BankMessage.InvalidAddress -> stringResource(R.string.bank_msg_invalid_address)
    is BankMessage.Synced -> stringResource(R.string.bank_msg_synced, message.created, message.updated, message.accounts) +
        if (message.skippedCardTotals > 0) " " + stringResource(R.string.bank_msg_synced_card_totals, message.skippedCardTotals) else ""
    BankMessage.Disconnected -> stringResource(R.string.bank_msg_disconnected)
    is BankMessage.Failed -> stringResource(bankFailureRes(message.reason))
}

internal fun bankFailureRes(reason: BankFailure): Int = when (reason) {
    BankFailure.NO_APPLICATION_ID -> R.string.bank_err_no_application_id
    BankFailure.NO_KEY -> R.string.bank_err_no_key
    BankFailure.UNAUTHORIZED -> R.string.bank_err_unauthorized
    BankFailure.CONSENT_EXPIRED -> R.string.bank_err_consent_expired
    BankFailure.RATE_LIMITED -> R.string.bank_err_rate_limited
    BankFailure.NETWORK -> R.string.bank_err_network
    BankFailure.SERVER -> R.string.bank_err_server
    BankFailure.INVALID_REPLY -> R.string.bank_err_invalid_reply
}

@Composable
private fun ConnectedSection(state: BankSyncUiState, actions: BankSyncActions, onDisconnect: () -> Unit) {
    val date = state.consentExpiresAtMillis?.let { DateFormat.getDateInstance(DateFormat.MEDIUM, appLocale()).format(Date(it)) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.bank_connected_to, state.bankName ?: ""), style = MaterialTheme.typography.titleMedium)
            state.accounts.forEach { AccountRow(it) }
            if (date != null) {
                val text = if (state.consent == ConsentStatus.EXPIRED) R.string.bank_consent_expired else R.string.bank_consent_until
                Text(
                    stringResource(text, date),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (state.consent == ConsentStatus.ACTIVE) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                )
            }
            if (state.consent == ConsentStatus.EXPIRING_SOON || state.consent == ConsentStatus.EXPIRED) {
                Button(onClick = actions.onReconnect, enabled = !state.busy) { Text(stringResource(R.string.bank_reconnect)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = actions.onSyncNow, enabled = !state.busy && state.consent != ConsentStatus.EXPIRED) {
                    Text(stringResource(R.string.bank_sync_now))
                }
                OutlinedButton(onClick = onDisconnect, enabled = !state.busy) { Text(stringResource(R.string.bank_disconnect)) }
            }
            state.lastSyncAt?.let {
                Text(
                    stringResource(R.string.bank_last_sync, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, appLocale()).format(Date(it))),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(stringResource(R.string.bank_sync_hint), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.bank_periodic), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(checked = state.periodic, onCheckedChange = actions.onSetPeriodic)
            }
            if (state.periodic) {
                Text(stringResource(R.string.bank_per_day), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (n in 1..BankSyncPolicy.MAX_PER_DAY) {
                        FilterChip(
                            selected = state.perDay == n,
                            onClick = { actions.onSetPerDay(n) },
                            label = { Text(stringResource(R.string.bank_per_day_option, n)) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountRow(account: StoredAccount) {
    val type = when (account.type?.uppercase()) {
        "CARD" -> stringResource(R.string.bank_account_card)
        "CACC" -> stringResource(R.string.bank_account_current)
        "SVGS" -> stringResource(R.string.bank_account_savings)
        else -> account.type ?: stringResource(R.string.bank_account_other)
    }
    Text("$type · ${account.maskedIban}" + (account.currency?.let { " · $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun SetupSection(state: BankSyncUiState, actions: BankSyncActions, onBrowser: () -> Unit) {
    val context = LocalContext.current
    var appId by rememberSaveable(state.applicationId) { mutableStateOf(state.applicationId) }
    var query by rememberSaveable { mutableStateOf(BankSyncController.DEFAULT_BANK_QUERY) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val saveFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val pem = state.certificate
        if (uri != null && pem != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { it.write(pem.toByteArray()) }
            } catch (_: java.io.IOException) {
                // The chosen place cannot be written: the certificate can still be copied or shared.
            }
        }
    }
    Text(stringResource(R.string.bank_intro), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.bank_steps_title), style = MaterialTheme.typography.titleSmall)
    listOf(
        R.string.bank_step_1, R.string.bank_step_2, R.string.bank_step_3, R.string.bank_step_4,
        R.string.bank_step_5, R.string.bank_step_6, R.string.bank_step_7,
    ).forEachIndexed { index, res -> Text("${index + 1}. " + stringResource(res, BankRedirect.REDIRECT_URL), style = MaterialTheme.typography.bodyMedium) }

    // Key and certificate
    Text(stringResource(R.string.bank_key_title), style = MaterialTheme.typography.titleSmall)
    Button(onClick = actions.onGenerateKey, enabled = !state.hasKey) {
        Text(stringResource(if (state.hasKey) R.string.bank_key_ready else R.string.bank_key_generate))
    }
    state.certificate?.let { pem ->
        Text(pem.trim(), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 10.sp), maxLines = 6)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { copyText(context, pem) }) { Text(stringResource(R.string.action_copy)) }
            OutlinedButton(onClick = { shareText(context, pem) }) { Text(stringResource(R.string.bank_cert_share)) }
            OutlinedButton(onClick = { saveFile.launch("ideas-bank-certificate.pem") }) { Text(stringResource(R.string.bank_cert_save)) }
        }
    }

    // Application id
    OutlinedTextField(
        value = appId,
        onValueChange = { appId = it },
        label = { Text(stringResource(R.string.bank_app_id)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedButton(onClick = { actions.onSaveApplicationId(appId) }, enabled = appId.trim() != state.applicationId) {
        Text(stringResource(R.string.bank_app_id_save))
    }
    if (state.applicationId.isNotEmpty() && state.connected) Text(stringResource(R.string.bank_app_id_change_hint), style = MaterialTheme.typography.bodySmall)

    // Bank picker
    Text(stringResource(R.string.bank_pick_title), style = MaterialTheme.typography.titleSmall)
    OutlinedButton(onClick = actions.onLoadBanks, enabled = !state.busy && state.applicationId.isNotEmpty() && state.hasKey) {
        Text(stringResource(R.string.bank_load_banks))
    }
    state.banks?.let { banks ->
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.bank_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        val shown = BankSyncController.filter(banks, query).take(MAX_BANKS_SHOWN)
        if (shown.isEmpty()) Text(stringResource(R.string.bank_no_match), style = MaterialTheme.typography.bodySmall)
        // A single match is the choice, so the default search needs no extra tap.
        val chosen = shown.firstOrNull { it.name == selected } ?: shown.singleOrNull()
        shown.forEach { bank ->
            FilterChip(selected = bank == chosen, onClick = { selected = bank.name }, label = { Text(bank.name) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { chosen?.let(actions.onConnect) }, enabled = chosen != null && !state.busy) { Text(stringResource(R.string.bank_connect)) }
            OutlinedButton(onClick = { chosen?.let { actions.onConnect(it); onBrowser() } }, enabled = chosen != null && !state.busy) {
                Text(stringResource(R.string.bank_connect_browser))
            }
        }
    }
}

@Composable
private fun PasteSection(actions: BankSyncActions) {
    var pasted by rememberSaveable { mutableStateOf("") }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.bank_paste_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.bank_paste_hint), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = pasted,
                onValueChange = { pasted = it },
                label = { Text(stringResource(R.string.bank_paste_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { actions.onFinishLogin(pasted); pasted = "" }, enabled = pasted.isNotBlank()) { Text(stringResource(R.string.bank_paste_finish)) }
                TextButton(onClick = actions.onCancelLogin) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

private const val MAX_BANKS_SHOWN = 8

private fun copyText(context: android.content.Context, text: String) {
    val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
    clipboard.setPrimaryClip(ClipData.newPlainText("certificate", text))
}

private fun shareText(context: android.content.Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
