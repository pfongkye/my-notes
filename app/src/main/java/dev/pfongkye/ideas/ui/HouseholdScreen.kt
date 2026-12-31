package dev.pfongkye.ideas.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.expenses.ScanResult
import dev.pfongkye.ideas.sync.HouseholdDevice
import dev.pfongkye.ideas.sync.HouseholdErrorKind
import dev.pfongkye.ideas.sync.HouseholdPermissions
import dev.pfongkye.ideas.sync.HouseholdUiState
import dev.pfongkye.ideas.sync.SyncPhase
import dev.pfongkye.ideas.sync.SyncProgress
import dev.pfongkye.ideas.sync.SyncSummary
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** What the household screen can ask for. Plain lambdas, so the screen can be shown without a view model. */
class HouseholdActions(
    val onBack: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onScan: () -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onCancelSync: () -> Unit = {},
    val onShowQr: () -> Unit = {},
    val onHideQr: () -> Unit = {},
    val onRotateKey: () -> Unit = {},
    val onLeave: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onOpenDuplicates: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
)

/** What the user asked that needs the Nearby permissions first. */
private enum class PendingAction { Create, Scan, Sync }

/** Settings > Household sync. Wires [HouseholdScreen] to the view model, the permission prompt and the code scanner. */
@Composable
fun HouseholdRoute(onBack: () -> Unit, onOpenDuplicates: () -> Unit) {
    val viewModel: HouseholdViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val duplicates by viewModel.duplicates.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var rationale by rememberSaveable { mutableStateOf<PendingAction?>(null) }

    fun run(action: PendingAction) {
        when (action) {
            PendingAction.Create -> viewModel.create()
            PendingAction.Sync -> viewModel.syncNow()
            PendingAction.Scan -> scope.launch {
                when (val result = GmsBarcodeScannerAdapter(context).scan()) {
                    is ScanResult.Code -> viewModel.join(result.value)
                    ScanResult.Failed -> viewModel.scanFailed()
                    ScanResult.Cancelled -> Unit
                }
            }
        }
    }

    var afterPermissions by rememberSaveable { mutableStateOf<PendingAction?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // A refusal is not repeated here: "Sync now" reports it as an error with the way to the settings.
        afterPermissions?.let(::run)
        afterPermissions = null
    }

    fun withPermissions(action: PendingAction) {
        if (HouseholdPermissions.missing(context).isEmpty()) run(action) else rationale = action
    }

    // Leaving the screen closes the radio. A rotation is not leaving.
    DisposableEffect(Unit) {
        onDispose { if (context.findActivity()?.isChangingConfigurations != true) viewModel.cancelSync() }
    }

    HouseholdScreen(
        state = state,
        duplicates = duplicates,
        actions = HouseholdActions(
            onBack = onBack,
            onCreate = { withPermissions(PendingAction.Create) },
            onScan = { withPermissions(PendingAction.Scan) },
            onSyncNow = { withPermissions(PendingAction.Sync) },
            onCancelSync = viewModel::cancelSync,
            onShowQr = viewModel::showQr,
            onHideQr = viewModel::hideQr,
            onRotateKey = viewModel::rotateKey,
            onLeave = viewModel::leave,
            onDismiss = viewModel::dismiss,
            onOpenDuplicates = onOpenDuplicates,
            onOpenSettings = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
        ),
    )

    rationale?.let { action ->
        AlertDialog(
            onDismissRequest = { rationale = null },
            title = { Text(stringResource(R.string.household_permission_title)) },
            text = { Text(stringResource(R.string.household_permission_body)) },
            confirmButton = {
                TextButton(onClick = {
                    rationale = null
                    afterPermissions = action
                    permissions.launch(HouseholdPermissions.missing(context).toTypedArray())
                }) { Text(stringResource(R.string.household_permission_continue)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    rationale = null
                    // Creating or joining only needs the permissions later, at "Sync now"; syncing cannot go on without them.
                    if (action != PendingAction.Sync) run(action)
                }) { Text(stringResource(if (action == PendingAction.Sync) R.string.action_cancel else R.string.household_permission_skip)) }
            },
        )
    }
}

/**
 * The household screen for any [HouseholdUiState]. Stateless apart from the open dialogs and the QR reveal, so a
 * screenshot test can render each state. [duplicates] is the number of held expenses waiting for review.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HouseholdScreen(
    state: HouseholdUiState,
    actions: HouseholdActions,
    duplicates: Int = 0,
    qrInitiallyRevealed: Boolean = false,
) {
    BackHandler(onBack = actions.onBack)
    var confirmRotate by rememberSaveable { mutableStateOf(false) }
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.household_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                HouseholdUiState.NotSetUp -> NotSetUp(actions)
                is HouseholdUiState.ShowingQr -> ShowingQr(state, actions, qrInitiallyRevealed)
                is HouseholdUiState.Paired -> {
                    DevicesSection(state.devices)
                    DuplicatesCard(duplicates, actions)
                    PairedActions(actions, onRotate = { confirmRotate = true }, onLeave = { confirmLeave = true })
                }
                is HouseholdUiState.Syncing -> SyncingCard(state.progress, actions)
                is HouseholdUiState.Done -> {
                    DoneCard(state.summary)
                    DevicesSection(state.devices)
                    DuplicatesCard(maxOf(duplicates, state.summary.held), actions)
                    PairedActions(actions, onRotate = { confirmRotate = true }, onLeave = { confirmLeave = true })
                }
                is HouseholdUiState.Error -> ErrorCard(state.kind, actions)
            }
        }
    }
    if (confirmRotate) {
        AlertDialog(
            onDismissRequest = { confirmRotate = false },
            title = { Text(stringResource(R.string.household_remove_title)) },
            text = { Text(stringResource(R.string.household_remove_body)) },
            confirmButton = {
                TextButton(onClick = { confirmRotate = false; actions.onRotateKey() }) { Text(stringResource(R.string.household_remove_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmRotate = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.household_leave_title)) },
            text = { Text(stringResource(R.string.household_leave_body)) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; actions.onLeave() }) { Text(stringResource(R.string.household_leave_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun NotSetUp(actions: HouseholdActions) {
    Text(stringResource(R.string.household_intro), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.household_not_synced), style = MaterialTheme.typography.bodySmall)
    Button(onClick = actions.onCreate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_create)) }
    OutlinedButton(onClick = actions.onScan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_join)) }
}

@Composable
private fun ShowingQr(state: HouseholdUiState.ShowingQr, actions: HouseholdActions, revealed: Boolean) {
    if (state.keyChanged) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Text(stringResource(R.string.household_key_changed), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Text(stringResource(R.string.household_qr_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.household_qr_body), style = MaterialTheme.typography.bodyMedium)
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(stringResource(R.string.household_qr_warning), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
    QrPanel(state.qrText, initiallyRevealed = revealed)
    Button(onClick = actions.onHideQr, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_qr_done)) }
}

@Composable
private fun DevicesSection(devices: List<HouseholdDevice>) {
    Text(stringResource(R.string.household_devices_title), style = MaterialTheme.typography.titleMedium)
    if (devices.isEmpty()) {
        Text(stringResource(R.string.household_devices_none), style = MaterialTheme.typography.bodyMedium)
        return
    }
    devices.forEach { device ->
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(device.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    device.lastSync?.let { stringResource(R.string.household_device_last, dateText(it)) } ?: stringResource(R.string.household_device_never),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun DuplicatesCard(count: Int, actions: HouseholdActions) {
    if (count <= 0) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.household_done_duplicates, count, count), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = actions.onOpenDuplicates) { Text(stringResource(R.string.household_duplicates_review)) }
        }
    }
}

@Composable
private fun PairedActions(actions: HouseholdActions, onRotate: () -> Unit, onLeave: () -> Unit) {
    Button(onClick = actions.onSyncNow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_sync_now)) }
    OutlinedButton(onClick = actions.onShowQr, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_add_phone)) }
    OutlinedButton(onClick = onRotate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_remove_devices)) }
    TextButton(onClick = onLeave, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_leave)) }
}

@Composable
private fun SyncingCard(progress: SyncProgress, actions: HouseholdActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text(
                    if (progress.phase == SyncPhase.Syncing && progress.peerName != null) {
                        stringResource(R.string.household_syncing_with, progress.peerName)
                    } else {
                        stringResource(R.string.household_syncing_search)
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(stringResource(R.string.household_syncing_hint), style = MaterialTheme.typography.bodySmall)
            if (progress.devicesDone > 0) {
                Text(
                    stringResource(R.string.household_syncing_counts, progress.added, progress.updated, progress.deleted),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    OutlinedButton(onClick = actions.onCancelSync, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
}

@Composable
private fun DoneCard(summary: SyncSummary) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.household_done_title), style = MaterialTheme.typography.titleSmall)
            Text(pluralStringResource(R.plurals.household_done_devices, summary.devices, summary.devices), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.household_done_received, summary.added, summary.updated, summary.deleted), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.household_done_sent, summary.sent), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun ErrorCard(kind: HouseholdErrorKind, actions: HouseholdActions) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(stringResource(householdErrorText(kind)), modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
    when (kind) {
        HouseholdErrorKind.PermissionMissing -> {
            Button(onClick = actions.onOpenSettings, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_open_settings)) }
            OutlinedButton(onClick = actions.onSyncNow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_retry)) }
        }
        HouseholdErrorKind.InvalidQr, HouseholdErrorKind.UnsupportedQr, HouseholdErrorKind.ScanFailed ->
            Button(onClick = actions.onScan, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.household_scan_again)) }
        HouseholdErrorKind.PlayServicesMissing, HouseholdErrorKind.UnsupportedVersion, HouseholdErrorKind.WrongHousehold -> Unit
        else -> Button(onClick = actions.onSyncNow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_retry)) }
    }
    TextButton(onClick = actions.onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_ok)) }
}

/** The message for each error kind. */
fun householdErrorText(kind: HouseholdErrorKind): Int = when (kind) {
    HouseholdErrorKind.PermissionMissing -> R.string.household_error_permission
    HouseholdErrorKind.PlayServicesMissing -> R.string.household_error_play_services
    HouseholdErrorKind.RadioUnavailable -> R.string.household_error_radio
    HouseholdErrorKind.NothingNearby -> R.string.household_error_nothing
    HouseholdErrorKind.WrongHousehold -> R.string.household_error_wrong
    HouseholdErrorKind.UnsupportedVersion -> R.string.household_error_version
    HouseholdErrorKind.AuthFailed -> R.string.household_error_auth
    HouseholdErrorKind.Interrupted -> R.string.household_error_interrupted
    HouseholdErrorKind.Corrupt -> R.string.household_error_corrupt
    HouseholdErrorKind.InvalidQr -> R.string.household_error_qr
    HouseholdErrorKind.UnsupportedQr -> R.string.household_error_qr_version
    HouseholdErrorKind.ScanFailed -> R.string.household_error_scan
}

@Composable
private fun dateText(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
