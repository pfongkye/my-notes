package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.expenses.BudgetAlertEvent
import dev.pfongkye.ideas.sync.nearby.PlayServicesCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** A phone of the household as the screen lists it. [lastSync] is the time of the last finished sync (ms), null if never. */
data class HouseholdDevice(val deviceId: String, val name: String, val lastSync: Long?)

/** What went wrong, in the terms of what the user can do about it. */
enum class HouseholdErrorKind {
    /** Bluetooth or nearby devices permission denied: ask again or open the app settings. */
    PermissionMissing,

    /** Google Play services is missing, disabled or too old: Nearby Connections is part of it. */
    PlayServicesMissing,

    /** The radio could not start (Bluetooth or Wi-Fi off). */
    RadioUnavailable,

    /** The window ended and no other phone of the household was found. */
    NothingNearby,

    /** A phone showed up that belongs to another household. */
    WrongHousehold,

    /** The other phone runs a version of the protocol this one cannot speak: update the app on one of them. */
    UnsupportedVersion,

    /** The other phone claimed our household but did not know the key (the key was changed on one of the phones). */
    AuthFailed,

    /** The connection dropped. Syncing again resumes. */
    Interrupted,

    /** A message could not be read. */
    Corrupt,

    /** The scanned QR code is not a household code. */
    InvalidQr,

    /** The QR code comes from a newer version of the app. */
    UnsupportedQr,

    /** The code scanner could not start. */
    ScanFailed,
}

enum class SyncPhase { Searching, Syncing }

/** [peerName] is the phone being synced, when known. The counts are expenses received so far in this window. */
data class SyncProgress(
    val phase: SyncPhase = SyncPhase.Searching,
    val peerName: String? = null,
    val devicesDone: Int = 0,
    val added: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
)

/** What a finished window did on this phone, summed over the phones it synced with. [held] are the possible duplicates. */
data class SyncSummary(
    val devices: Int,
    val added: Int,
    val updated: Int,
    val deleted: Int,
    val held: Int,
    val sent: Int,
)

/** The household screen's state. */
sealed interface HouseholdUiState {
    /** No household yet: create one or join by scanning. */
    data object NotSetUp : HouseholdUiState

    /** The QR code of this household for another phone to scan. [keyChanged] is true right after the key was replaced. */
    data class ShowingQr(val qrText: String, val keyChanged: Boolean = false) : HouseholdUiState

    /** In a household. [devices] are the phones synced with so far. */
    data class Paired(val devices: List<HouseholdDevice>) : HouseholdUiState

    data class Syncing(val progress: SyncProgress) : HouseholdUiState

    data class Done(val summary: SyncSummary, val devices: List<HouseholdDevice>) : HouseholdUiState

    data class Error(val kind: HouseholdErrorKind) : HouseholdUiState
}

/** The database side of the household, behind an interface so the controller is tested without Room. */
interface HouseholdData {
    suspend fun devices(): List<HouseholdDevice>

    /** Leaving: forget the devices and the held expenses (see [SyncLog.leave]). */
    suspend fun leave()

    /** The key changed: forget the devices. */
    suspend fun forgetPeers()
}

/** Runs one session. The production one builds a [SyncSession] on the app database. */
fun interface SyncSessionRunner {
    @Throws(SyncError::class)
    suspend fun run(channel: SyncChannel, role: SyncRole, key: ByteArray, deviceId: String, deviceName: String): SyncReport
}

/**
 * The state machine behind the household screen. It owns no radio and no database: the [store], [data], [transports],
 * [sessions], [permissions] and [playServices] are given, so every transition is tested with fakes.
 *
 * "Sync now" opens a window ([windowMs], 45 s by default) in which this phone is findable and looks for the others. For
 * each phone of the household found, the phone with the smaller device id connects ([SyncRole.INITIATOR]), the other one
 * accepts. Sessions run one after another (a mutex), so what was pulled from B is there when C pulls (relay). New
 * phones are still welcome until the window ends; it ends [idleMs] after the last session finished with none running,
 * or at [windowMs] (a session that is running then finishes first). A second tap on "Sync now" while a window is open
 * does nothing. Cancelling (leaving the screen) closes the radio and returns to [HouseholdUiState.Paired].
 *
 * Errors of single sessions do not hide the ones that worked: the window ends as [HouseholdUiState.Done] when at least
 * one session finished, else as the error of the first one that failed, else as `NothingNearby`.
 */
class HouseholdController(
    private val store: HouseholdStore,
    private val data: HouseholdData,
    private val sessions: SyncSessionRunner,
    private val transports: SyncTransportFactory,
    private val permissions: PermissionCheck,
    private val playServices: PlayServicesCheck,
    private val alerts: suspend (List<BudgetAlertEvent>) -> Unit = {},
    private val windowMs: Long = WINDOW_MS,
    private val idleMs: Long = IDLE_MS,
    private val stepMs: Long = STEP_MS,
) {
    private val mutableState = MutableStateFlow<HouseholdUiState>(HouseholdUiState.NotSetUp)
    val state: StateFlow<HouseholdUiState> = mutableState.asStateFlow()

    private val window = Mutex()
    private val sessionLock = Mutex()

    /** The scope of the open window, so that [leave] can end it. */
    @Volatile
    private var windowJob: Job? = null

    /** Reads the stored household. Hides a shown QR, ends a result screen, and leaves a running sync alone. */
    suspend fun refresh() {
        if (mutableState.value is HouseholdUiState.Syncing) return
        mutableState.value = idle()
    }

    private suspend fun idle(): HouseholdUiState =
        if (store.joined) HouseholdUiState.Paired(data.devices()) else HouseholdUiState.NotSetUp

    /** Starts a household with a new key and shows its QR code. */
    suspend fun createHousehold() {
        if (busy() || store.joined) return
        store.create()
        mutableState.value = HouseholdUiState.ShowingQr(store.qrText().orEmpty())
    }

    /** Shows the QR code of the current household, for adding a phone. */
    fun showQr() {
        if (busy()) return
        store.qrText()?.let { mutableState.value = HouseholdUiState.ShowingQr(it) }
    }

    suspend fun hideQr() {
        if (mutableState.value is HouseholdUiState.ShowingQr) mutableState.value = idle()
    }

    /** Joins the household of a scanned QR [text]. A bad code leaves the stored household as it was. */
    suspend fun join(text: String) {
        if (busy()) return
        val before = store.key()
        when (store.join(text)) {
            JoinResult.Joined -> {
                // A different key is a different household: the devices and cursors of the old one mean nothing.
                if (before != null && !before.contentEquals(store.key())) data.forgetPeers()
                mutableState.value = idle()
            }
            JoinResult.UnsupportedVersion -> mutableState.value = HouseholdUiState.Error(HouseholdErrorKind.UnsupportedQr)
            JoinResult.Malformed, JoinResult.BadKey -> mutableState.value = HouseholdUiState.Error(HouseholdErrorKind.InvalidQr)
        }
    }

    /** The scanner could not run (not the same as a cancelled scan, which needs nothing). */
    fun scanFailed() {
        if (!busy()) mutableState.value = HouseholdUiState.Error(HouseholdErrorKind.ScanFailed)
    }

    /**
     * "Remove devices and change the key": a new key and a new QR code, same device id. Phones that still have the old
     * key cannot sync with this one; every phone to keep must scan the new code.
     */
    suspend fun rotateKey() {
        if (busy() || !store.joined) return
        store.rotate()
        data.forgetPeers()
        mutableState.value = HouseholdUiState.ShowingQr(store.qrText().orEmpty(), keyChanged = true)
    }

    /**
     * Forgets the key and the devices. The expenses stay (see [SyncLog.leave]). Also used by "delete all data". An
     * open window is cancelled and awaited first, so no session keeps the key or writes sync rows after the household
     * was left.
     */
    suspend fun leave() {
        windowJob?.cancel()
        window.withLock {
            store.leave()
            data.leave()
            mutableState.value = HouseholdUiState.NotSetUp
        }
    }

    suspend fun dismiss() {
        val current = mutableState.value
        if (current is HouseholdUiState.Error || current is HouseholdUiState.Done) mutableState.value = idle()
    }

    /** Posts the budget alerts that something received or reviewed raised. */
    suspend fun postAlerts(events: List<BudgetAlertEvent>) {
        if (events.isNotEmpty()) alerts(events)
    }

    private fun busy() = mutableState.value is HouseholdUiState.Syncing

    /** Runs one sync window and returns when it ended. Does nothing when one is already open. */
    suspend fun syncNow() {
        if (!window.tryLock()) return
        try {
            val key = store.key()
            if (key == null) {
                mutableState.value = HouseholdUiState.NotSetUp
                return
            }
            if (permissions.missing().isNotEmpty()) {
                mutableState.value = HouseholdUiState.Error(HouseholdErrorKind.PermissionMissing)
                return
            }
            if (!playServices.isAvailable()) {
                mutableState.value = HouseholdUiState.Error(HouseholdErrorKind.PlayServicesMissing)
                return
            }
            runWindow(key)
        } finally {
            window.unlock()
        }
    }

    private suspend fun runWindow(key: ByteArray) {
        val deviceId = store.deviceId()
        val deviceName = store.deviceName()
        val known = data.devices().associateBy { it.deviceId }
        mutableState.value = HouseholdUiState.Syncing(SyncProgress())
        val transport = transports.create(SyncCrypto.householdTag(key), deviceId)
        try {
            try {
                transport.open()
            } catch (e: IOException) {
                finish(HouseholdUiState.Error(HouseholdErrorKind.RadioUnavailable))
                return
            }
            val outcome = openWindow(transport, key, deviceId, deviceName, known)
            val devices = data.devices()
            finish(
                when {
                    outcome.reports.isNotEmpty() -> HouseholdUiState.Done(summaryOf(outcome.reports), devices)
                    outcome.errors.isNotEmpty() -> HouseholdUiState.Error(kindOf(outcome.errors.first()))
                    else -> HouseholdUiState.Error(HouseholdErrorKind.NothingNearby)
                },
            )
        } finally {
            // Also on cancel: the radio is released and a screen that is gone does not leave "syncing" behind.
            transport.close()
            if (mutableState.value is HouseholdUiState.Syncing) mutableState.value = idle()
        }
    }

    /** Sets the end state, unless the user left the household meanwhile. */
    private fun finish(next: HouseholdUiState) {
        mutableState.update { if (it is HouseholdUiState.Syncing) next else it }
    }

    private class Outcome(val reports: List<SyncReport>, val errors: List<SyncError>)

    private suspend fun openWindow(
        transport: SyncTransport,
        key: ByteArray,
        deviceId: String,
        deviceName: String,
        known: Map<String, HouseholdDevice>,
    ): Outcome = coroutineScope {
        windowJob = coroutineContext[Job]
        val reports = CopyOnWriteArrayList<SyncReport>()
        val errors = CopyOnWriteArrayList<SyncError>()
        val started = ConcurrentHashMap.newKeySet<String>()
        val running = AtomicInteger()
        val sessionsEnded = AtomicInteger()

        fun session(role: SyncRole, peerName: String?, open: suspend () -> SyncChannel) {
            running.incrementAndGet()
            launch {
                try {
                    sessionLock.withLock {
                        updateProgress { it.copy(phase = SyncPhase.Syncing, peerName = peerName ?: it.peerName) }
                        val channel = try {
                            open()
                        } catch (e: IOException) {
                            errors += SyncError.Interrupted(e)
                            return@withLock
                        }
                        var report: SyncReport? = null
                        try {
                            report = sessions.run(channel, role, key, deviceId, deviceName).also { reports += it }
                            updateProgress {
                                it.copy(
                                    peerName = report.peerName,
                                    devicesDone = it.devicesDone + 1,
                                    added = it.added + report.added,
                                    updated = it.updated + report.updated,
                                    deleted = it.deleted + report.deleted,
                                )
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: SyncError) {
                            errors += e
                        } catch (e: Exception) {
                            errors += SyncError.Interrupted(e)
                        } finally {
                            channel.close()
                        }
                        // After the session: a notification that fails must not turn a finished sync into an error. Only the
                        // report of this session counts: after a failed one the last report belongs to an earlier session.
                        try {
                            report?.let { postAlerts(it.alerts) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                        }
                    }
                } finally {
                    sessionsEnded.incrementAndGet()
                    running.decrementAndGet()
                }
            }
        }

        val finding = launch {
            transport.peers().collect { peer ->
                val id = peer.deviceId ?: return@collect
                // The phone with the smaller id connects; the other one waits for the connection.
                if (deviceId < id && started.add(id)) session(SyncRole.INITIATOR, known[id]?.name) { transport.connect(peer) }
            }
        }
        val accepting = launch {
            transport.incoming().collect { channel -> session(SyncRole.RESPONDER, null) { channel } }
        }

        // The idle time counts from the first tick that finds no session running after one ended.
        var idleSince = -1L
        var elapsed = 0L
        while (elapsed < windowMs) {
            delay(stepMs)
            elapsed += stepMs
            if (running.get() == 0 && sessionsEnded.get() > 0) {
                if (idleSince < 0) idleSince = elapsed
                if (elapsed - idleSince >= idleMs) break
            } else {
                idleSince = -1
            }
        }
        finding.cancel()
        accepting.cancel()
        // Running sessions are children of this scope: coroutineScope returns when they are done.
        Outcome(reports, errors)
    }

    private fun updateProgress(change: (SyncProgress) -> SyncProgress) {
        mutableState.update { if (it is HouseholdUiState.Syncing) HouseholdUiState.Syncing(change(it.progress)) else it }
    }

    private fun summaryOf(reports: List<SyncReport>) = SyncSummary(
        devices = reports.map { it.peerId }.distinct().size,
        added = reports.sumOf { it.added },
        updated = reports.sumOf { it.updated },
        deleted = reports.sumOf { it.deleted },
        held = reports.sumOf { it.held },
        sent = reports.sumOf { it.sent },
    )

    private fun kindOf(error: SyncError) = when (error) {
        is SyncError.WrongHousehold -> HouseholdErrorKind.WrongHousehold
        is SyncError.UnsupportedProtocol -> HouseholdErrorKind.UnsupportedVersion
        is SyncError.AuthFailed -> HouseholdErrorKind.AuthFailed
        is SyncError.Interrupted -> HouseholdErrorKind.Interrupted
        is SyncError.Corrupt -> HouseholdErrorKind.Corrupt
    }

    companion object {
        const val WINDOW_MS = 45_000L
        const val IDLE_MS = 10_000L
        const val STEP_MS = 250L
    }
}
