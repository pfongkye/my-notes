package dev.pfongkye.ideas.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.backup.BackupController
import dev.pfongkye.ideas.backup.BackupUiState
import dev.pfongkye.ideas.backup.LibraryInfo
import dev.pfongkye.ideas.backup.ManifestCounts
import dev.pfongkye.ideas.backup.RestoreSource
import dev.pfongkye.ideas.backup.SafFolderAccess
import dev.pfongkye.ideas.backup.WorkBackupJobs
import dev.pfongkye.ideas.capture.RecorderState
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Thin Android wrapper of [BackupController]: gives it the real folder, WorkManager and the app container. */
class BackupViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val jobs = WorkBackupJobs(application, container.backupPrefs)
    private val controller = BackupController(
        store = container.backupPrefs,
        access = SafFolderAccess(application),
        jobs = jobs,
        library = object : LibraryInfo {
            override fun counts(): ManifestCounts = container.libraryCounts()
            override fun isRecording(): Boolean = RecorderState.state.value.recording
        },
        appSchemaVersion = IdeasDatabase.VERSION,
    )

    val state: StateFlow<BackupUiState> = controller.state

    init {
        viewModelScope.launch(Dispatchers.IO) { jobs.status.collect(controller::onJobStatus) }
    }

    private fun io(block: () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { block() }
    }

    fun refresh() = io(controller::refresh)

    fun onFolderPicked(tree: Uri?) {
        if (tree != null) io { controller.onFolderPicked(tree.toString()) }
    }

    fun backupNow() = io(controller::startBackup)

    fun restoreFromFolder(name: String) = io { controller.requestRestore(RestoreSource.InFolder(name)) }

    fun restoreFromFile(uri: Uri?) {
        if (uri != null) io { controller.requestRestore(RestoreSource.PickedFile(uri.toString())) }
    }

    fun confirmRestore() = io(controller::confirmRestore)

    fun dismissPlan() = controller.dismissPlan()

    fun delete(name: String) = io { controller.delete(name) }

    fun cancelJob() = controller.cancelJob()

    fun dismissResult() = io(controller::dismissResult)

    fun dismissNotice() = controller.dismissNotice()
}
