package dev.pfongkye.ideas.ui

import android.text.format.Formatter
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.backup.BackupFailure
import dev.pfongkye.ideas.backup.BackupItem
import dev.pfongkye.ideas.backup.BackupUiState
import dev.pfongkye.ideas.backup.FolderPermission
import dev.pfongkye.ideas.backup.JobKind
import dev.pfongkye.ideas.backup.JobOutcome
import dev.pfongkye.ideas.backup.JobPhase
import dev.pfongkye.ideas.backup.JobStatus
import dev.pfongkye.ideas.backup.Notice
import dev.pfongkye.ideas.backup.RejectReason
import dev.pfongkye.ideas.backup.RestorePlan
import dev.pfongkye.ideas.backup.SchemaDecision
import java.text.DateFormat
import java.util.Date

/** What the screen can ask for. Plain lambdas, so the screen can be shown without a view model. */
class BackupActions(
    val onBack: () -> Unit,
    val onChooseFolder: () -> Unit,
    val onBackupNow: () -> Unit,
    val onRestoreFromFile: () -> Unit,
    val onRestore: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onCancelJob: () -> Unit,
    val onDismissResult: () -> Unit,
    val onDismissNotice: () -> Unit,
    val onConfirmRestore: () -> Unit,
    val onDismissPlan: () -> Unit,
)

/** Settings > Backup and restore. Wires [BackupScreen] to the pickers and the view model. */
@Composable
fun BackupRoute(onBack: () -> Unit) {
    val viewModel: BackupViewModel = viewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), viewModel::onFolderPicked)
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), viewModel::restoreFromFile)
    // Every time the screen opens: is the saved folder still allowed, what does it hold?
    LaunchedEffect(Unit) { viewModel.refresh() }
    BackupScreen(
        state,
        BackupActions(
            onBack = onBack,
            onChooseFolder = { folderPicker.launch(null) },
            onBackupNow = viewModel::backupNow,
            onRestoreFromFile = { filePicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
            onRestore = viewModel::restoreFromFolder,
            onDelete = viewModel::delete,
            onCancelJob = viewModel::cancelJob,
            onDismissResult = viewModel::dismissResult,
            onDismissNotice = viewModel::dismissNotice,
            onConfirmRestore = viewModel::confirmRestore,
            onDismissPlan = viewModel::dismissPlan,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(state: BackupUiState, actions: BackupActions) {
    var toDelete by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.backup_title)) },
                navigationIcon = { TextButton(onClick = actions.onBack) { Text(stringResource(R.string.action_back)) } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.remind && state.job !is JobStatus.Running) ReminderCard(state.lastBackupAt)
            JobCard(state.job, actions)
            NoticeCard(state, actions)
            Text(stringResource(R.string.backup_intro), style = MaterialTheme.typography.bodyMedium)
            FolderCard(state, actions)
            Button(
                onClick = actions.onBackupNow,
                enabled = !state.busy && state.folder?.permission == FolderPermission.KEPT,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.backup_now)) }
            Text(
                state.lastBackupAt?.let { stringResource(R.string.backup_last, dateText(it)) } ?: stringResource(R.string.backup_last_none),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.backup_unencrypted), style = MaterialTheme.typography.bodySmall)

            if (state.folder?.permission == FolderPermission.KEPT) {
                Text(stringResource(R.string.backup_list_title), style = MaterialTheme.typography.titleMedium)
                if (state.backups.isEmpty()) {
                    Text(stringResource(R.string.backup_list_empty), style = MaterialTheme.typography.bodyMedium)
                }
                state.backups.forEach { item -> BackupRow(item, !state.busy, actions.onRestore) { toDelete = it } }
            }
            OutlinedButton(onClick = actions.onRestoreFromFile, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.backup_restore_file))
            }
        }
    }
    toDelete?.let { name ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.backup_delete_title)) },
            text = { Text(stringResource(R.string.backup_delete_body, name)) },
            confirmButton = {
                TextButton(onClick = { toDelete = null; actions.onDelete(name) }) { Text(stringResource(R.string.backup_delete)) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    state.plan?.let { RestorePlanDialog(it, actions) }
}

@Composable
private fun dateText(millis: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

@Composable
private fun ReminderCard(lastBackupAt: Long?) {
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.backup_reminder_title), style = MaterialTheme.typography.titleSmall)
            Text(
                stringResource(if (lastBackupAt == null) R.string.backup_reminder_none else R.string.backup_reminder_old),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun FolderCard(state: BackupUiState, actions: BackupActions) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val folder = state.folder
            if (folder == null) {
                Text(stringResource(R.string.backup_no_folder), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(stringResource(R.string.backup_folder_provider), style = MaterialTheme.typography.titleSmall)
                Text(folder.authority.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                folder.providerLabel?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(
                    stringResource(if (folder.permission == FolderPermission.KEPT) R.string.backup_access_kept else R.string.backup_access_lost),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(stringResource(R.string.backup_help_drive), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = actions.onChooseFolder, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (folder == null) R.string.backup_choose_folder else R.string.backup_change_folder))
            }
        }
    }
}

@Composable
private fun BackupRow(item: BackupItem, enabled: Boolean, onRestore: (String) -> Unit, onDelete: (String) -> Unit) {
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.backup_item_info, dateText(item.createdAt), Formatter.formatShortFileSize(context, item.size)), style = MaterialTheme.typography.titleSmall)
            Text(item.name, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { onRestore(item.name) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.backup_restore))
                }
                OutlinedButton(onClick = { onDelete(item.name) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.backup_delete))
                }
            }
        }
    }
}

@Composable
private fun JobCard(job: JobStatus, actions: BackupActions) {
    val context = LocalContext.current
    when (job) {
        JobStatus.Idle -> Unit
        is JobStatus.Running -> Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (job.kind == JobKind.BACKUP) R.string.backup_notification_backup else R.string.backup_notification_restore),
                    style = MaterialTheme.typography.titleSmall,
                )
                val done = Formatter.formatShortFileSize(context, job.bytesDone)
                val total = Formatter.formatShortFileSize(context, job.bytesTotal)
                Text(
                    when (job.phase) {
                        JobPhase.PREPARING, JobPhase.CHECKING -> stringResource(R.string.backup_phase_preparing)
                        JobPhase.WRITING -> stringResource(R.string.backup_phase_writing, done, total)
                        JobPhase.VERIFYING -> stringResource(R.string.backup_phase_verifying)
                        JobPhase.COPYING -> stringResource(R.string.backup_phase_copying, done, total)
                        JobPhase.APPLYING -> stringResource(R.string.backup_phase_applying)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (job.phase == JobPhase.WRITING && job.filesTotal > 0) {
                    Text(stringResource(R.string.backup_progress_files, job.filesDone, job.filesTotal), style = MaterialTheme.typography.bodySmall)
                }
                if ((job.phase == JobPhase.WRITING || job.phase == JobPhase.COPYING) && job.bytesTotal > 0) {
                    LinearProgressIndicator(progress = { (job.bytesDone.toFloat() / job.bytesTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                OutlinedButton(onClick = actions.onCancelJob, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
            }
        }
        is JobStatus.Finished -> {
            val ok = job.outcome is JobOutcome.BackupDone
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer),
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (val outcome = job.outcome) {
                        is JobOutcome.BackupDone -> {
                            Text(stringResource(R.string.backup_done_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                stringResource(R.string.backup_done_detail, outcome.name, Formatter.formatShortFileSize(context, outcome.zipBytes)),
                                style = MaterialTheme.typography.bodySmall,
                            )
                            Text(stringResource(R.string.backup_success), style = MaterialTheme.typography.bodyMedium)
                        }
                        else -> {
                            Text(
                                stringResource(if (job.kind == JobKind.BACKUP) R.string.backup_failed_title else R.string.restore_failed_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(stringResource(outcomeMessage(outcome)), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    TextButton(onClick = actions.onDismissResult) { Text(stringResource(R.string.backup_dismiss)) }
                }
            }
        }
    }
}

/** The text of a job that did not produce a finished backup. */
fun outcomeMessage(outcome: JobOutcome): Int = when (outcome) {
    is JobOutcome.BackupDone -> R.string.backup_success
    JobOutcome.RestoreDone -> R.string.restore_done_title
    JobOutcome.Cancelled -> R.string.backup_cancelled
    is JobOutcome.Failed -> when (outcome.failure) {
        BackupFailure.NO_SPACE -> R.string.backup_failed_space
        BackupFailure.FOLDER_ACCESS -> R.string.backup_failed_folder
        BackupFailure.WRITE_FAILED -> R.string.backup_failed_write
        BackupFailure.RENAME_FAILED -> R.string.backup_failed_rename
        BackupFailure.VERIFY_FAILED -> R.string.backup_failed_verify
        BackupFailure.CHANGED_DURING_BACKUP -> R.string.backup_failed_changed
    }
    is JobOutcome.RestoreFailed ->
        if (outcome.rolledBack) R.string.restore_failed_rolled_back else R.string.restore_failed_not_rolled_back
    is JobOutcome.Rejected ->
        when (outcome.reason) {
            RejectReason.NEWER_SCHEMA -> R.string.restore_rejected_newer
            RejectReason.LIBRARY_CHANGED -> R.string.restore_rejected_changed
            else -> R.string.restore_rejected_other
        }
}

@Composable
private fun NoticeCard(state: BackupUiState, actions: BackupActions) {
    val notice = state.notice ?: return
    val detail = state.noticeDetail.orEmpty()
    val text = when (notice) {
        Notice.NO_FOLDER -> stringResource(R.string.backup_notice_no_folder)
        Notice.FOLDER_LOST -> stringResource(R.string.backup_notice_lost)
        Notice.BUSY -> stringResource(R.string.backup_notice_busy)
        Notice.RECORDING -> stringResource(R.string.backup_notice_recording)
        Notice.NOT_A_BACKUP -> stringResource(R.string.backup_notice_not_backup)
        Notice.NEWER_SCHEMA -> stringResource(R.string.backup_notice_newer, detail)
        Notice.READ_FAILED -> stringResource(R.string.backup_notice_read, detail)
        Notice.DELETE_FAILED -> stringResource(R.string.backup_notice_delete)
        Notice.FOLDER_ERROR -> stringResource(R.string.backup_notice_folder, detail)
    }
    Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = actions.onDismissNotice) { Text(stringResource(R.string.backup_dismiss)) }
        }
    }
}

@Composable
private fun RestorePlanDialog(plan: RestorePlan, actions: BackupActions) {
    val context = LocalContext.current
    val m = plan.manifest
    AlertDialog(
        onDismissRequest = actions.onDismissPlan,
        title = { Text(stringResource(R.string.restore_plan_title)) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(
                        R.string.restore_plan_backup,
                        dateText(m.createdAt), m.counts.captures, m.counts.cards, m.files.size, Formatter.formatShortFileSize(context, m.totalBytes),
                    ),
                )
                Text(stringResource(R.string.restore_plan_current, plan.current.captures, plan.current.cards))
                if (plan.schema == SchemaDecision.OLDER_MIGRATES) Text(stringResource(R.string.restore_plan_older))
                Text(stringResource(R.string.restore_plan_warning))
            }
        },
        confirmButton = { TextButton(onClick = actions.onConfirmRestore) { Text(stringResource(R.string.restore_plan_confirm)) } },
        dismissButton = { TextButton(onClick = actions.onDismissPlan) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Shown after a restore closed the database: the process must restart before the app is used again. */
@Composable
fun RestoreFinishedScreen(finished: dev.pfongkye.ideas.backup.RestoreFinished, onRestart: () -> Unit) {
    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val outcome = finished.outcome
            if (outcome == JobOutcome.RestoreDone) {
                Text(stringResource(R.string.restore_done_title), style = MaterialTheme.typography.headlineSmall)
                val c = finished.counts
                Text(stringResource(R.string.restore_done_detail, c?.captures ?: 0, c?.cards ?: 0, finished.files), style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(stringResource(R.string.restore_failed_title), style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(outcomeMessage(outcome)), style = MaterialTheme.typography.bodyMedium)
            }
            Button(onClick = onRestart, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.restore_restart)) }
        }
    }
}
