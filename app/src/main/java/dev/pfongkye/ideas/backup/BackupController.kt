package dev.pfongkye.ideas.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Where the chosen folder and the last backup time are remembered. Not part of any backup. */
interface BackupFolderStore {
    var folder: String?
    var lastBackupAt: Long?

    /** Id of the finished job whose message the user dismissed. */
    var dismissedJobId: String?
}

/** The folder side of the screen: permission, provider and listing. The real one uses the Storage Access Framework. */
interface FolderAccess {
    /** Asks Android to keep read and write access to [tree] across restarts. Returns an error text, or null. */
    fun persist(tree: String): String?

    fun hasAccess(tree: String): Boolean
    fun authority(tree: String): String?
    fun providerLabel(tree: String): String?

    /** All files of the folder, or throws when it cannot be listed. */
    fun list(tree: String): List<BackupFileInfo>

    fun delete(tree: String, name: String): Boolean

    /** Reads only the manifest of the backup, or null when it is not one. Throws on read errors. */
    fun peekManifest(tree: String?, source: RestoreSource): BackupManifest?
}

/** Starts and cancels the single backup or restore job. At most one runs at a time. */
interface BackupJobs {
    val status: kotlinx.coroutines.flow.Flow<JobStatus>
    fun startBackup(tree: String): StartResult
    fun startRestore(source: RestoreSource, tree: String?): StartResult
    fun cancel()
}

/** What the controller needs to know about the app. */
interface LibraryInfo {
    /** Counts of the live library. Runs off the main thread. */
    fun counts(): ManifestCounts

    fun isRecording(): Boolean
}

enum class FolderPermission { NONE, KEPT, LOST }

data class FolderState(
    val uri: String,
    val authority: String?,
    val providerLabel: String?,
    val permission: FolderPermission,
    /** Set when the folder is allowed but could not be listed. */
    val listError: String? = null,
)

data class BackupItem(val name: String, val createdAt: Long, val size: Long)

/** What the user must confirm before the library is replaced. */
data class RestorePlan(
    val source: RestoreSource,
    val manifest: BackupManifest,
    val current: ManifestCounts,
    val schema: SchemaDecision,
)

/** A short message about the last action. The screen maps it to a localized text. */
enum class Notice { NO_FOLDER, FOLDER_LOST, BUSY, RECORDING, NOT_A_BACKUP, NEWER_SCHEMA, READ_FAILED, DELETE_FAILED, FOLDER_ERROR }

data class BackupUiState(
    val folder: FolderState? = null,
    val backups: List<BackupItem> = emptyList(),
    val lastBackupAt: Long? = null,
    val remind: Boolean = false,
    val job: JobStatus = JobStatus.Idle,
    val plan: RestorePlan? = null,
    val notice: Notice? = null,
    val noticeDetail: String? = null,
    val libraryCounts: ManifestCounts = ManifestCounts(0, 0, 0),
) {
    val busy: Boolean get() = job is JobStatus.Running
}

/**
 * Logic of the backup screen without Android types, so it runs in JVM tests with fakes. Methods block
 * (listing a cloud folder is slow), so the view model calls them off the main thread.
 *
 * Rule: a backup and a restore never run together. The screen is told through [BackupUiState.busy], and
 * every start is checked again here and by [BackupJobs] (WorkManager unique work), which is the real guard.
 */
class BackupController(
    private val store: BackupFolderStore,
    private val access: FolderAccess,
    private val jobs: BackupJobs,
    private val library: LibraryInfo,
    private val appSchemaVersion: Int,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    /** Reloads folder, backup list, last backup date and the reminder. */
    fun refresh() {
        val tree = store.folder
        val counts = library.counts()
        var folder: FolderState? = null
        var backups = emptyList<BackupItem>()
        var notice: Notice? = null
        var detail: String? = null
        if (tree != null) {
            val kept = access.hasAccess(tree)
            var listError: String? = null
            if (kept) {
                try {
                    backups = BackupFormat.sortBackups(access.list(tree)).map {
                        BackupItem(it.name, BackupFormat.parseName(it.name) ?: it.lastModified, it.size)
                    }
                } catch (e: Exception) {
                    listError = describe(e)
                    notice = Notice.FOLDER_ERROR
                    detail = listError
                }
            } else {
                notice = Notice.FOLDER_LOST
            }
            folder = FolderState(
                uri = tree,
                authority = access.authority(tree),
                providerLabel = access.providerLabel(tree),
                permission = if (kept) FolderPermission.KEPT else FolderPermission.LOST,
                listError = listError,
            )
        }
        val last = listOfNotNull(store.lastBackupAt, backups.firstOrNull()?.createdAt).maxOrNull()
        _state.update {
            it.copy(
                folder = folder,
                backups = backups,
                lastBackupAt = last,
                libraryCounts = counts,
                remind = BackupFormat.shouldRemind(clock(), last, counts.captures + counts.cards > 0),
                notice = notice ?: it.notice?.takeIf { n -> n != Notice.FOLDER_LOST && n != Notice.FOLDER_ERROR },
                noticeDetail = if (notice != null) detail else it.noticeDetail,
            )
        }
    }

    fun onJobStatus(status: JobStatus) {
        val finished = _state.value.job is JobStatus.Running && status !is JobStatus.Running
        _state.update { it.copy(job = status) }
        if (finished) refresh()
    }

    /** [tree] was picked with the system picker. Keeps access across restarts and remembers the folder. */
    fun onFolderPicked(tree: String) {
        val error = access.persist(tree)
        if (error != null) {
            _state.update { it.copy(notice = Notice.FOLDER_ERROR, noticeDetail = error) }
            return
        }
        store.folder = tree
        _state.update { it.copy(notice = null, noticeDetail = null) }
        refresh()
    }

    fun startBackup() {
        if (_state.value.busy) return notify(Notice.BUSY)
        val folder = _state.value.folder ?: return notify(Notice.NO_FOLDER)
        if (folder.permission != FolderPermission.KEPT) return notify(Notice.FOLDER_LOST)
        when (jobs.startBackup(folder.uri)) {
            StartResult.BUSY -> notify(Notice.BUSY)
            StartResult.STARTED -> _state.update { it.copy(notice = null, noticeDetail = null) }
        }
    }

    /** Reads the manifest of [source] and asks for confirmation. Nothing changes yet. */
    fun requestRestore(source: RestoreSource) {
        if (_state.value.busy) return notify(Notice.BUSY)
        if (library.isRecording()) return notify(Notice.RECORDING)
        val manifest = try {
            access.peekManifest(store.folder, source)
        } catch (e: Exception) {
            return notify(Notice.READ_FAILED, describe(e))
        } ?: return notify(Notice.NOT_A_BACKUP)
        if (manifest.formatVersion != BackupManifest.FORMAT_VERSION) return notify(Notice.NOT_A_BACKUP)
        val schema = SchemaCompatibility.decide(manifest.schemaVersion, appSchemaVersion)
        if (schema == SchemaDecision.NEWER_REFUSED) {
            return notify(Notice.NEWER_SCHEMA, "${manifest.appVersionName} (${manifest.schemaVersion})")
        }
        _state.update { it.copy(plan = RestorePlan(source, manifest, library.counts(), schema), notice = null, noticeDetail = null) }
    }

    fun dismissPlan() = _state.update { it.copy(plan = null) }

    fun confirmRestore() {
        val plan = _state.value.plan ?: return
        _state.update { it.copy(plan = null) }
        if (_state.value.busy) return notify(Notice.BUSY)
        if (library.isRecording()) return notify(Notice.RECORDING)
        when (jobs.startRestore(plan.source, store.folder)) {
            StartResult.BUSY -> notify(Notice.BUSY)
            StartResult.STARTED -> _state.update { it.copy(notice = null, noticeDetail = null) }
        }
    }

    fun delete(name: String) {
        if (_state.value.busy) return notify(Notice.BUSY)
        val tree = store.folder ?: return notify(Notice.NO_FOLDER)
        val ok = try {
            access.delete(tree, name)
        } catch (e: Exception) {
            false
        }
        if (!ok) notify(Notice.DELETE_FAILED)
        refresh()
    }

    fun cancelJob() = jobs.cancel()

    /** Hides the message of the finished job. */
    fun dismissResult() {
        val job = _state.value.job
        if (job is JobStatus.Finished) store.dismissedJobId = job.id
        _state.update { it.copy(job = JobStatus.Idle, notice = null, noticeDetail = null) }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null, noticeDetail = null) }

    private fun notify(notice: Notice, detail: String? = null) {
        _state.update { it.copy(notice = notice, noticeDetail = detail) }
    }

    private fun describe(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".trim().take(300)
}
