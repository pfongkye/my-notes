package dev.pfongkye.ideas.backup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pfongkye.ideas.AppContainer
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadScheduler
import dev.pfongkye.ideas.ai.pipeline.ProcessingWorker
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Keys of the input, progress and output data of [BackupWorker]. */
object BackupKeys {
    const val KIND = "kind"
    const val TREE = "tree"
    const val SOURCE = "source"
    const val PHASE = "phase"
    const val FILES_DONE = "files_done"
    const val FILES_TOTAL = "files_total"
    const val BYTES_DONE = "bytes_done"
    const val BYTES_TOTAL = "bytes_total"
    const val OUTCOME = "outcome"
    const val NAME = "name"
    const val ZIP_BYTES = "zip_bytes"
}

/**
 * Starts the one backup or restore job. Both use the same unique work name with [ExistingWorkPolicy.KEEP]:
 * while one is unfinished a second request is refused, so a backup cannot run during a restore or the
 * other way round. WorkManager keeps this rule even if the screen is gone.
 */
class WorkBackupJobs(context: Context, private val store: BackupFolderStore) : BackupJobs {
    private val appContext = context.applicationContext
    private val work get() = WorkManager.getInstance(appContext)

    override val status: Flow<JobStatus> = WorkManager.getInstance(appContext).getWorkInfosForUniqueWorkFlow(UNIQUE_NAME).map { infos ->
        val info = infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()
        info?.let(::toStatus) ?: JobStatus.Idle
    }

    private fun toStatus(info: WorkInfo): JobStatus {
        val kind = if (BackupKeys.KIND + ":" + JobKind.RESTORE.name in info.tags) JobKind.RESTORE else JobKind.BACKUP
        if (!info.state.isFinished) {
            val p = info.progress
            val phase = JobPhase.entries.firstOrNull { it.name == p.getString(BackupKeys.PHASE) } ?: JobPhase.PREPARING
            return JobStatus.Running(
                kind, phase, p.getInt(BackupKeys.FILES_DONE, 0), p.getInt(BackupKeys.FILES_TOTAL, 0),
                p.getLong(BackupKeys.BYTES_DONE, 0), p.getLong(BackupKeys.BYTES_TOTAL, 0),
            )
        }
        if (info.id.toString() == store.dismissedJobId) return JobStatus.Idle
        val out = info.outputData
        val outcome = when (info.state) {
            WorkInfo.State.CANCELLED -> JobOutcome.Cancelled
            else -> JobOutcome.decode(out.getString(BackupKeys.OUTCOME), out.getString(BackupKeys.NAME).orEmpty(), out.getLong(BackupKeys.ZIP_BYTES, 0))
                ?: JobOutcome.Failed(BackupFailure.WRITE_FAILED)
        }
        return JobStatus.Finished(info.id.toString(), kind, outcome)
    }

    /** Checked on the calling thread: the controller runs this off the main thread. */
    private fun anyUnfinished(): Boolean = work.getWorkInfosForUniqueWork(UNIQUE_NAME).get().any { !it.state.isFinished }

    private fun enqueue(kind: JobKind, input: Data): StartResult {
        if (anyUnfinished()) return StartResult.BUSY
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setInputData(input)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .addTag(TAG)
            .addTag(BackupKeys.KIND + ":" + kind.name)
            .build()
        // KEEP is the second guard: if another job slipped in since the check, this request is dropped.
        work.enqueueUniqueWork(UNIQUE_NAME, ExistingWorkPolicy.KEEP, request).result.get()
        return StartResult.STARTED
    }

    override fun startBackup(tree: String): StartResult =
        enqueue(JobKind.BACKUP, workDataOf(BackupKeys.KIND to JobKind.BACKUP.name, BackupKeys.TREE to tree))

    override fun startRestore(source: RestoreSource, tree: String?): StartResult =
        enqueue(
            JobKind.RESTORE,
            workDataOf(BackupKeys.KIND to JobKind.RESTORE.name, BackupKeys.SOURCE to source.encode(), BackupKeys.TREE to tree),
        )

    override fun cancel() {
        work.cancelUniqueWork(UNIQUE_NAME)
    }

    companion object {
        const val UNIQUE_NAME = "backup-job"
        const val TAG = "backup"
    }
}

/**
 * Runs a backup or a restore as expedited work with a foreground notification (type dataSync, the same
 * declaration as model downloads), progress and a cancel action. A foreground-service-like job survives
 * leaving the app. Expedited work can still be stopped by the system when its quota is gone; then the
 * engine deletes the partial file (the next run also removes leftovers).
 */
class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val kind get() = JobKind.entries.firstOrNull { it.name == inputData.getString(BackupKeys.KIND) } ?: JobKind.BACKUP
    private var lastReport = 0L

    override suspend fun doWork(): Result {
        try {
            setForeground(foregroundInfo(BackupProgress(0, 0, 0, 0), JobPhase.PREPARING))
        } catch (e: Exception) {
            Log.w(TAG, "Could not start the foreground notification for the backup", e)
        }
        val container = (applicationContext as IdeasApp).container
        val outcome = withContext(Dispatchers.IO) {
            try {
                if (kind == JobKind.BACKUP) backup(container) else restore(container)
            } catch (e: BackupCancelledException) {
                JobOutcome.Cancelled
            } catch (e: BackupException) {
                Log.w(TAG, "Backup job failed", e)
                JobOutcome.Failed(e.failure)
            } catch (e: IOException) {
                Log.w(TAG, "Backup job failed", e)
                JobOutcome.Failed(BackupFailure.WRITE_FAILED)
            } catch (e: SecurityException) {
                Log.w(TAG, "Backup job lost access", e)
                JobOutcome.Failed(BackupFailure.FOLDER_ACCESS)
            }
        }
        val data = when (outcome) {
            is JobOutcome.BackupDone -> workDataOf(BackupKeys.OUTCOME to outcome.encode(), BackupKeys.NAME to outcome.name, BackupKeys.ZIP_BYTES to outcome.zipBytes)
            else -> workDataOf(BackupKeys.OUTCOME to outcome.encode())
        }
        return Result.success(data)
    }

    private fun workDir() = File(applicationContext.noBackupFilesDir, "backup-work")

    private fun backup(container: AppContainer): JobOutcome {
        val tree = inputData.getString(BackupKeys.TREE) ?: return JobOutcome.Failed(BackupFailure.FOLDER_ACCESS)
        if (!SafFolderAccess(applicationContext).hasAccess(tree)) return JobOutcome.Failed(BackupFailure.FOLDER_ACCESS)
        val workDir = workDir()
        cleanWorkDir(workDir)
        val destination = TreeBackupDestination(SafDocumentTree(applicationContext, Uri.parse(tree)))
        try {
            destination.cleanupPartials()
        } catch (e: IOException) {
            throw BackupException("The folder cannot be listed", e, BackupFailure.FOLDER_ACCESS)
        }
        val info = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
        val source = BackupSource(
            databaseFile = applicationContext.getDatabasePath(DATABASE_NAME),
            mediaDir = File(applicationContext.filesDir, "media"),
            pdfDir = File(applicationContext.noBackupFilesDir, "pdf"),
            receiptsDir = File(applicationContext.filesDir, "expenses/receipts"),
            settings = PrefsSettingsBackup(applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)),
            workDir = workDir,
            appVersionName = info.versionName.orEmpty(),
            appVersionCode = info.longVersionCode,
        )
        val result = BackupEngine(source).runVerified(
            destination,
            onProgress = { report(it, if (it.filesDone == it.filesTotal) JobPhase.VERIFYING else JobPhase.WRITING) },
            isCancelled = { isStopped },
        )
        container.backupPrefs.lastBackupAt = result.manifest.createdAt
        return JobOutcome.BackupDone(result.name, result.zipBytes)
    }

    private suspend fun restore(container: AppContainer): JobOutcome {
        val source = inputData.getString(BackupKeys.SOURCE)?.let(RestoreSource::decode) ?: return JobOutcome.Failed(BackupFailure.FOLDER_ACCESS)
        val tree = inputData.getString(BackupKeys.TREE)
        val workDir = workDir()
        cleanWorkDir(workDir)
        val incoming = File(workDir, "incoming/restore.zip")
        var dbClosed = false
        try {
            val manifest = SafFolderAccess(applicationContext).peekManifest(tree, source)
                ?: return JobOutcome.Rejected(RejectReason.NOT_A_BACKUP)
            val needed = 2 * manifest.totalBytes + SPACE_MARGIN
            incoming.parentFile?.mkdirs()
            if (incoming.parentFile?.usableSpace ?: 0L < needed) return JobOutcome.Failed(BackupFailure.NO_SPACE)

            // Stop everything that uses the database or the library files, then free the on-device models.
            val manager = WorkManager.getInstance(applicationContext)
            withContext(Dispatchers.IO) {
                manager.cancelAllWorkByTag(ProcessingWorker.TAG).result.get()
                manager.cancelAllWorkByTag(ModelDownloadScheduler.TAG).result.get()
            }
            container.onDeviceRuntime.release()

            val targets = restoreTargets(workDir, container) { dbClosed = true }
            // Anything written from here on makes the swap refuse (RestoreApplier compares this stamp).
            val stamp = LibraryStamp.of(targets)
            report(BackupProgress(0, 1, 0, manifest.totalBytes), JobPhase.COPYING)
            SafFolderAccess(applicationContext).openSource(tree, source).use { input ->
                incoming.outputStream().use { out ->
                    val buffer = ByteArray(BackupEngine.BUFFER)
                    var copied = 0L
                    while (true) {
                        if (isStopped) throw BackupCancelledException()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        copied += n
                        report(BackupProgress(0, 1, copied, manifest.totalBytes), JobPhase.COPYING)
                    }
                }
            }
            report(BackupProgress(0, 1, 0, 0), JobPhase.APPLYING)
            return when (val result = RestoreApplier(targets).apply(incoming, isCancelled = { isStopped }, libraryStamp = stamp)) {
                is RestoreResult.Success -> {
                    val m = result.manifest
                    container.restoreFinished.value = RestoreFinished(JobOutcome.RestoreDone, m.counts, m.files.size, m.totalBytes)
                    JobOutcome.RestoreDone
                }
                is RestoreResult.Rejected -> JobOutcome.Rejected(result.reason)
                is RestoreResult.Failed -> {
                    val outcome = JobOutcome.RestoreFailed(result.rolledBack)
                    // Room was closed before the swap failed, so the app must restart even though nothing changed.
                    if (dbClosed) container.restoreFinished.value = RestoreFinished(outcome, null)
                    outcome
                }
            }
        } finally {
            File(workDir, "incoming").deleteRecursively()
        }
    }

    private fun restoreTargets(workDir: File, container: AppContainer, onClosed: () -> Unit) = RestoreTargets(
        databaseFile = applicationContext.getDatabasePath(DATABASE_NAME),
        mediaDir = File(applicationContext.filesDir, "media"),
        pdfDir = File(applicationContext.noBackupFilesDir, "pdf"),
        receiptsDir = File(applicationContext.filesDir, "expenses/receipts"),
        workDir = workDir,
        settings = PrefsSettingsBackup(applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)),
        appSchemaVersion = IdeasDatabase.VERSION,
        syncRestoreFlag = dev.pfongkye.ideas.sync.PrefsSyncRestoreFlag(applicationContext),
        closeDatabase = {
            onClosed()
            container.closeDatabase()
        },
    )

    /** Removes what a run that was killed left behind. Never touches the `safety` folder of a restore. */
    private fun cleanWorkDir(workDir: File) {
        workDir.listFiles()?.filter { it.name.startsWith("snapshot-") || it.name == "incoming" || it.name == "staging" }?.forEach { it.deleteRecursively() }
    }

    private fun report(progress: BackupProgress, phase: JobPhase) {
        val now = System.currentTimeMillis()
        if (now - lastReport < REPORT_INTERVAL_MS && progress.filesDone != progress.filesTotal) return
        lastReport = now
        setProgressAsync(
            workDataOf(
                BackupKeys.PHASE to phase.name,
                BackupKeys.FILES_DONE to progress.filesDone,
                BackupKeys.FILES_TOTAL to progress.filesTotal,
                BackupKeys.BYTES_DONE to progress.bytesDone,
                BackupKeys.BYTES_TOTAL to progress.bytesTotal,
            ),
        )
        try {
            setForegroundAsync(foregroundInfo(progress, phase))
        } catch (e: Exception) {
            // The foreground start can be refused. The job goes on as normal work.
        }
    }

    /** Also used by WorkManager to start expedited work on Android 11 and older. */
    override suspend fun getForegroundInfo(): ForegroundInfo = foregroundInfo(BackupProgress(0, 0, 0, 0), JobPhase.PREPARING)

    private fun foregroundInfo(progress: BackupProgress, phase: JobPhase): ForegroundInfo {
        val ctx = applicationContext
        val manager = ctx.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, ctx.getString(R.string.backup_channel_name), NotificationManager.IMPORTANCE_LOW))
        val title = ctx.getString(if (kind == JobKind.BACKUP) R.string.backup_notification_backup else R.string.backup_notification_restore)
        val builder = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(null, ctx.getString(R.string.action_cancel), WorkManager.getInstance(ctx).createCancelPendingIntent(id)).build(),
            )
        if (progress.filesTotal > 0 && phase == JobPhase.WRITING) {
            builder.setContentText(ctx.getString(R.string.backup_progress_files, progress.filesDone, progress.filesTotal))
            builder.setProgress(100, if (progress.bytesTotal > 0) (progress.bytesDone * 100 / progress.bytesTotal).toInt() else 0, progress.bytesTotal <= 0)
        } else {
            builder.setProgress(0, 0, true)
        }
        return ForegroundInfo(NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private companion object {
        const val TAG = "BackupWorker"
        const val CHANNEL_ID = "backup"
        const val NOTIFICATION_ID = 4500
        const val DATABASE_NAME = "ideas.db"
        const val REPORT_INTERVAL_MS = 500L
        const val SPACE_MARGIN = 32L * 1024 * 1024
    }
}
