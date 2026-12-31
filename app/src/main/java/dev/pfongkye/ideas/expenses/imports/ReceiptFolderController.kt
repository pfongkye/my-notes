package dev.pfongkye.ideas.expenses.imports

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pfongkye.ideas.IdeasApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** What the settings screen shows about the watched folder. */
data class ReceiptFolderState(
    val treeUri: String? = null,
    val status: ReceiptFolderStatus = ReceiptFolderStatus.NOT_SET,
    val nameFilter: String = "",
    val autoCheck: Boolean = false,
    val lastCheckAt: Long = 0,
    val lastResult: ImportSummary? = null,
    val checking: Boolean = false,
)

/** Switches the periodic check on and off. */
interface ReceiptFolderSchedule {
    fun schedule()

    fun cancel()
}

/**
 * The actions of the watched-folder settings: pick, clear, check now, switch the automatic check. The screen of
 * these settings only observes [state] and calls these methods.
 */
class ReceiptFolderController(
    private val store: ReceiptFolderStore,
    private val scanner: ReceiptFolderScanner,
    private val lister: FolderLister,
    private val schedule: ReceiptFolderSchedule,
) {
    private val _state = MutableStateFlow(read(checking = false))
    val state: StateFlow<ReceiptFolderState> = _state.asStateFlow()
    private val openedScan = AtomicBoolean(false)

    /** Keeps the permission on [treeUri] (read only), remembers it and forgets what the old folder had shown. */
    fun pick(treeUri: String) {
        store.treeUri?.takeIf { it != treeUri }?.let(lister::release)
        lister.persist(treeUri)
        store.treeUri = treeUri
        store.status = ReceiptFolderStatus.OK
        store.seen = emptySet()
        publish()
    }

    /** Stops watching. The receipts already imported stay. */
    fun clear() {
        store.treeUri?.let(lister::release)
        store.treeUri = null
        store.status = ReceiptFolderStatus.NOT_SET
        store.autoCheck = false
        store.seen = emptySet()
        store.lastResult = null
        store.lastCheckAt = 0
        schedule.cancel()
        publish()
    }

    fun setNameFilter(filter: String) {
        store.nameFilter = filter.trim()
        publish()
    }

    /** The periodic check runs only while this is on (off by default). */
    fun setAuto(enabled: Boolean) {
        store.autoCheck = enabled
        if (enabled && store.treeUri != null) schedule.schedule() else schedule.cancel()
        publish()
    }

    suspend fun checkNow(): ScanResult {
        _state.value = read(checking = true)
        return try {
            scanner.scan()
        } finally {
            publish()
        }
    }

    /** Once per process, when the expenses module comes to the foreground. Also makes sure the periodic check is queued when it is on. */
    suspend fun scanOnAppOpen(): ScanResult? {
        if (store.treeUri == null) return null
        if (store.autoCheck) schedule.schedule()
        if (!openedScan.compareAndSet(false, true)) return null
        return checkNow()
    }

    private fun publish() {
        _state.value = read(checking = false)
    }

    private fun read(checking: Boolean) = ReceiptFolderState(
        treeUri = store.treeUri,
        status = store.status,
        nameFilter = store.nameFilter,
        autoCheck = store.autoCheck,
        lastCheckAt = store.lastCheckAt,
        lastResult = store.lastResult,
        checking = checking,
    )
}

/** The periodic check: every 12 hours, not on a low battery, only while "Check automatically" is on. */
class WorkManagerReceiptFolderSchedule(context: Context) : ReceiptFolderSchedule {
    private val manager = WorkManager.getInstance(context.applicationContext)

    override fun schedule() {
        val request = PeriodicWorkRequestBuilder<ReceiptFolderWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .build()
        manager.enqueueUniquePeriodicWork(ReceiptFolderWorker.WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancel() {
        manager.cancelUniqueWork(ReceiptFolderWorker.WORK_NAME)
    }

    companion object {
        const val PERIOD_HOURS = 12L
    }
}

class ReceiptFolderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as IdeasApp).container
        container.receiptFolder.checkNow()
        return Result.success()
    }

    companion object {
        const val WORK_NAME = "receipt-folder-check"
    }
}
