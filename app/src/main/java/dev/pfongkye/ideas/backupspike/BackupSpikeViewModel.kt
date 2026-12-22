package dev.pfongkye.ideas.backupspike

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SpikePhase { IDLE, WRITING, VERIFYING }

/** Whether the app still holds the permission of the saved folder. */
enum class PermissionStatus { NO_FOLDER, KEPT, LOST }

enum class SpikeErrorKind { FOLDER, WRITE, VERIFY }

data class SpikeError(val kind: SpikeErrorKind, val detail: String)

data class WriteResult(val bytes: Long, val nanos: Long)

data class VerifyResult(val smallOk: Boolean, val largeOk: Boolean, val bytes: Long, val nanos: Long)

data class BackupSpikeState(
    val folder: String? = null,
    val authority: String? = null,
    val providerLabel: String? = null,
    val permission: PermissionStatus = PermissionStatus.NO_FOLDER,
    /** Null until the folder was listed once. */
    val listable: Boolean? = null,
    val phase: SpikePhase = SpikePhase.IDLE,
    val progress: Long = 0,
    val progressTotal: Long = 0,
    val write: WriteResult? = null,
    val verify: VerifyResult? = null,
    val error: SpikeError? = null,
)

/**
 * State of the experimental backup spike. Everything runs off the main thread. The only persisted value
 * is the picked folder, in its own preferences file, so removing the spike leaves nothing behind.
 */
class BackupSpikeViewModel(application: Application) : AndroidViewModel(application) {
    private val saf = SafSpike(application)
    private val prefs = application.getSharedPreferences("backup_spike", android.content.Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(BackupSpikeState())
    val state: StateFlow<BackupSpikeState> = _state.asStateFlow()
    private var job: Job? = null

    private fun folder(): Uri? = prefs.getString(KEY_FOLDER, null)?.let(Uri::parse)

    /** Re-checks the saved folder: permission kept after a restart, and whether the provider still lists it. */
    fun refresh() {
        val tree = folder()
        if (tree == null) {
            _state.update { it.copy(folder = null, authority = null, providerLabel = null, permission = PermissionStatus.NO_FOLDER, listable = null) }
            return
        }
        viewModelScope.launch {
            val (kept, label, listError) = withContext(Dispatchers.IO) {
                val kept = saf.hasPersistedAccess(tree)
                Triple(kept, tree.authority?.let(saf::providerLabel), if (kept) saf.listError(tree) else null)
            }
            _state.update {
                it.copy(
                    folder = tree.toString(),
                    authority = tree.authority,
                    providerLabel = label,
                    permission = if (kept) PermissionStatus.KEPT else PermissionStatus.LOST,
                    listable = if (kept) listError == null else null,
                    error = if (listError != null) SpikeError(SpikeErrorKind.FOLDER, listError) else it.error?.takeIf { e -> e.kind != SpikeErrorKind.FOLDER },
                )
            }
        }
    }

    fun onFolderPicked(tree: Uri?) {
        if (tree == null) return
        try {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: Exception) {
            _state.update { it.copy(error = SpikeError(SpikeErrorKind.FOLDER, SafSpike.describe(e))) }
            return
        }
        prefs.edit { putString(KEY_FOLDER, tree.toString()) }
        _state.update { it.copy(write = null, verify = null, error = null) }
        refresh()
    }

    fun writeTestFiles() {
        val tree = folder() ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(phase = SpikePhase.WRITING, progress = 0, progressTotal = SpikeMath.LARGE_BYTES, write = null, verify = null, error = null) }
            try {
                val small = saf.write(tree, SpikeMath.SMALL_NAME, "text/plain") { out ->
                    val bytes = SpikeMath.smallContent()
                    out.write(bytes)
                    SpikeMath.sha256(bytes)
                }
                val large = saf.write(tree, SpikeMath.LARGE_NAME, "application/octet-stream") { out ->
                    SpikeMath.generate(SpikeMath.LARGE_BYTES, SpikeMath.SEED, out) { done -> report(this, done) }
                }
                _state.update {
                    it.copy(phase = SpikePhase.IDLE, write = WriteResult(small.bytes + large.bytes, small.nanos + large.nanos))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(phase = SpikePhase.IDLE, error = SpikeError(SpikeErrorKind.WRITE, SafSpike.describe(e))) }
            }
        }
    }

    fun verify() {
        val tree = folder() ?: return
        if (job?.isActive == true) return
        job = viewModelScope.launch(Dispatchers.IO) {
            _state.update { it.copy(phase = SpikePhase.VERIFYING, progress = 0, progressTotal = SpikeMath.LARGE_BYTES, verify = null, error = null) }
            try {
                // The expected hashes are recomputed from the fixed seed, so this also works after an app restart.
                val smallExpected = SpikeMath.sha256(SpikeMath.smallContent())
                val largeExpected = SpikeMath.generate(SpikeMath.LARGE_BYTES, SpikeMath.SEED, null)
                val small = saf.read(tree, SpikeMath.SMALL_NAME) { }
                val large = saf.read(tree, SpikeMath.LARGE_NAME) { done -> report(this, done) }
                _state.update {
                    it.copy(
                        phase = SpikePhase.IDLE,
                        verify = VerifyResult(
                            smallOk = SpikeMath.sameHash(smallExpected, small.sha256),
                            largeOk = large.bytes == SpikeMath.LARGE_BYTES && SpikeMath.sameHash(largeExpected, large.sha256),
                            bytes = small.bytes + large.bytes,
                            nanos = small.nanos + large.nanos,
                        ),
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(phase = SpikePhase.IDLE, error = SpikeError(SpikeErrorKind.VERIFY, SafSpike.describe(e))) }
            }
        }
    }

    private fun report(scope: CoroutineScope, done: Long) {
        scope.ensureActive()
        _state.update { it.copy(progress = done) }
    }

    private companion object {
        const val KEY_FOLDER = "folder"
    }
}
