package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.sync.nearby.PlayServicesCheck
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

private class FakeData : HouseholdData {
    var devices = listOf<HouseholdDevice>()
    var leaves = 0
    var forgets = 0

    override suspend fun devices() = devices

    override suspend fun leave() {
        leaves++
    }

    override suspend fun forgetPeers() {
        forgets++
    }
}

private object NullChannel : SyncChannel {
    override suspend fun send(bytes: ByteArray) = Unit

    override suspend fun receive(): ByteArray? = null

    override fun close() = Unit
}

private class FakeTransport(
    private val found: List<PeerEndpoint> = emptyList(),
    private val arriving: List<SyncChannel> = emptyList(),
    private val openError: IOException? = null,
    private val connectError: IOException? = null,
) : SyncTransport {
    var opened = false
    var closed = false
    val connected = mutableListOf<PeerEndpoint>()

    override suspend fun open() {
        openError?.let { throw it }
        opened = true
    }

    override fun close() {
        closed = true
    }

    override fun peers(): Flow<PeerEndpoint> = found.asFlow()

    override suspend fun connect(peer: PeerEndpoint): SyncChannel {
        connectError?.let { throw it }
        connected += peer
        return NullChannel
    }

    override fun incoming(): Flow<SyncChannel> = if (arriving.isEmpty()) emptyFlow() else arriving.asFlow()
}

@OptIn(ExperimentalCoroutinesApi::class)
class HouseholdControllerTest {
    private val secrets = InMemorySecretStore()
    private val store = SecretHouseholdStore(secrets, defaultName = { "Mine" })
    private val data = FakeData()
    private var missingPermissions = emptyList<String>()
    private var playServices = true
    private var transport = FakeTransport()
    private var transportsCreated = 0
    private var tagUsed: String? = null
    private val roles = mutableListOf<Pair<SyncRole, String?>>()
    private val running = AtomicInteger()
    private var maxRunning = 0
    private var sessionTimeMs = 0L
    private var sessionResults = ArrayDeque<() -> SyncReport>()
    private val alertCalls = mutableListOf<Int>()

    init {
        // This phone is "m-self": "z-..." peers are larger (we connect), "a-..." ones smaller (they connect to us).
        secrets.setNamed("household_device_id", "m-self")
    }

    private fun report(peer: String, added: Int = 0, updated: Int = 0, deleted: Int = 0, held: Int = 0, sent: Int = 0) =
        SyncReport(peer, "name-$peer", added, updated, deleted, held, 0, sent)

    private fun TestScope.controller(windowMs: Long = 45_000, idleMs: Long = 10_000): HouseholdController {
        return HouseholdController(
            store = store,
            data = data,
            sessions = { _, role, _, _, _ ->
                roles += role to null
                maxRunning = maxOf(maxRunning, running.incrementAndGet())
                try {
                    if (sessionTimeMs > 0) delay(sessionTimeMs)
                    (sessionResults.removeFirstOrNull() ?: { report("peer") })()
                } finally {
                    running.decrementAndGet()
                }
            },
            transports = { tag, _ ->
                transportsCreated++
                tagUsed = tag
                transport
            },
            permissions = { missingPermissions },
            playServices = PlayServicesCheck { playServices },
            alerts = { alertCalls += it.size },
            windowMs = windowMs,
            idleMs = idleMs,
        )
    }

    private fun peer(id: String, tag: String = SyncCrypto.householdTag(store.key() ?: ByteArray(32))) =
        PeerEndpoint("ep-$id", SyncEndpointName.of(tag, id))

    private fun TestScope.record(c: HouseholdController): MutableList<HouseholdUiState> {
        val states = mutableListOf<HouseholdUiState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { c.state.collect { states += it } }
        return states
    }

    // ---- setting up

    @Test
    fun startsNotSetUpAndCreateShowsTheQr() = runTest {
        val c = controller()
        c.refresh()
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
        c.createHousehold()
        val shown = c.state.value as HouseholdUiState.ShowingQr
        assertEquals(store.qrText(), shown.qrText)
        assertFalse(shown.keyChanged)
        c.hideQr()
        assertEquals(HouseholdUiState.Paired(emptyList()), c.state.value)
    }

    @Test
    fun refreshShowsTheStoredHouseholdWithItsDevices() = runTest {
        store.create()
        data.devices = listOf(HouseholdDevice("d1", "Anna", 5L))
        val c = controller()
        c.refresh()
        assertEquals(HouseholdUiState.Paired(data.devices), c.state.value)
    }

    @Test
    fun joiningByQrSucceeds() = runTest {
        val other = SecretHouseholdStore(InMemorySecretStore(), defaultName = { "x" })
        other.create()
        val c = controller()
        c.join(other.qrText()!!)
        assertEquals(HouseholdUiState.Paired(emptyList()), c.state.value)
        assertTrue(store.key()!!.contentEquals(other.key()!!))
        assertEquals(0, data.forgets)
    }

    @Test
    fun aBadQrIsAnErrorAndLeavesTheStateAlone() = runTest {
        val c = controller()
        c.join("https://example.com")
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.InvalidQr), c.state.value)
        assertFalse(store.joined)
        c.dismiss()
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
    }

    @Test
    fun aQrOfANewerVersionHasItsOwnError() = runTest {
        val c = controller()
        c.join("ideas-household://join?v=2&k=AAAA")
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.UnsupportedQr), c.state.value)
    }

    @Test
    fun aQrWithAShortKeyIsInvalid() = runTest {
        val c = controller()
        c.join("ideas-household://join?v=1&k=AAAA")
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.InvalidQr), c.state.value)
    }

    @Test
    fun aBadQrWhilePairedKeepsTheHouseholdAndDismissGoesBackToIt() = runTest {
        val key = store.create()
        val c = controller()
        c.join("garbage")
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.InvalidQr), c.state.value)
        c.dismiss()
        assertEquals(HouseholdUiState.Paired(emptyList()), c.state.value)
        assertTrue(key.contentEquals(store.key()!!))
    }

    @Test
    fun joiningAnotherHouseholdForgetsTheOldDevices() = runTest {
        store.create()
        val other = SecretHouseholdStore(InMemorySecretStore(), defaultName = { "x" }).also { it.create() }
        val c = controller()
        c.join(other.qrText()!!)
        assertEquals(1, data.forgets)
        assertTrue(store.key()!!.contentEquals(other.key()!!))
    }

    @Test
    fun aFailedScannerIsAnError() = runTest {
        val c = controller()
        c.scanFailed()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.ScanFailed), c.state.value)
    }

    @Test
    fun leaveForgetsTheKeyAndTheDevices() = runTest {
        store.create()
        val c = controller()
        c.refresh()
        c.leave()
        assertFalse(store.joined)
        assertEquals(1, data.leaves)
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
    }

    @Test
    fun changingTheKeyShowsANewQrThatMustBeScannedAgain() = runTest {
        val before = store.create()
        val id = store.deviceId()
        val c = controller()
        c.rotateKey()
        val shown = c.state.value as HouseholdUiState.ShowingQr
        assertTrue(shown.keyChanged)
        assertEquals(store.qrText(), shown.qrText)
        assertFalse(before.contentEquals(store.key()!!))
        assertNotEquals(SyncCrypto.householdTag(before), SyncCrypto.householdTag(store.key()!!))
        assertEquals(id, store.deviceId())
        assertEquals(1, data.forgets)
    }

    @Test
    fun rotatingWithoutAHouseholdDoesNothing() = runTest {
        val c = controller()
        c.rotateKey()
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
        assertEquals(0, data.forgets)
    }

    // ---- syncing

    @Test
    fun syncNowWithoutAHouseholdDoesNotStartTheRadio() = runTest {
        val c = controller()
        c.syncNow()
        assertEquals(0, transportsCreated)
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
    }

    @Test
    fun aMissingPermissionStopsBeforeTheRadio() = runTest {
        store.create()
        missingPermissions = listOf("android.permission.BLUETOOTH_SCAN")
        val c = controller()
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.PermissionMissing), c.state.value)
        assertEquals(0, transportsCreated)
    }

    @Test
    fun missingPlayServicesStopsBeforeTheRadio() = runTest {
        store.create()
        playServices = false
        val c = controller()
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.PlayServicesMissing), c.state.value)
        assertEquals(0, transportsCreated)
    }

    @Test
    fun theRadioFailingToStartIsReportedAndReleased() = runTest {
        store.create()
        transport = FakeTransport(openError = IOException("off"))
        val c = controller()
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.RadioUnavailable), c.state.value)
        assertTrue(transport.closed)
    }

    @Test
    fun nothingNearbyEndsAtTheEndOfTheWindow() = runTest {
        store.create()
        val c = controller()
        val states = record(c)
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.NothingNearby), c.state.value)
        assertEquals(45_000L, testScheduler.currentTime)
        assertTrue(transport.opened)
        assertTrue(transport.closed)
        assertTrue(states.any { it is HouseholdUiState.Syncing })
        assertEquals(SyncCrypto.householdTag(store.key()!!), tagUsed)
    }

    @Test
    fun aLargerPeerIsConnectedToAndTheWindowEndsTenSecondsAfterTheSession() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionResults += { report("z-other", added = 2, updated = 1, deleted = 1, held = 1, sent = 3) }
        sessionTimeMs = 2_000
        val c = controller()
        val states = record(c)
        c.syncNow()
        assertEquals(listOf(SyncRole.INITIATOR), roles.map { it.first })
        assertEquals(listOf("ep-z-other"), transport.connected.map { it.endpointId })
        val done = c.state.value as HouseholdUiState.Done
        assertEquals(SyncSummary(devices = 1, added = 2, updated = 1, deleted = 1, held = 1, sent = 3), done.summary)
        // 2 s of session, then 10 s without a new phone (the loop steps by 250 ms).
        assertEquals(12_000L, testScheduler.currentTime)
        assertTrue(transport.closed)
        val syncing = states.filterIsInstance<HouseholdUiState.Syncing>()
        assertEquals(SyncPhase.Searching, syncing.first().progress.phase)
        val last = syncing.last().progress
        assertEquals(SyncPhase.Syncing, last.phase)
        assertEquals(1, last.devicesDone)
        assertEquals(2, last.added)
        assertEquals("name-z-other", last.peerName)
    }

    @Test
    fun aSmallerPeerConnectsToUsSoWeOnlyAnswer() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("a-other")), arriving = listOf(NullChannel))
        val c = controller()
        c.syncNow()
        assertEquals(listOf(SyncRole.RESPONDER), roles.map { it.first })
        assertTrue(transport.connected.isEmpty())
        assertTrue(c.state.value is HouseholdUiState.Done)
    }

    @Test
    fun peersOfAnotherHouseholdOrOurselvesAreNotConnectedTo() = runTest {
        store.create()
        // The transport already filters these; the controller must not rely on it for its own id.
        transport = FakeTransport(found = listOf(peer("m-self")))
        val c = controller()
        c.syncNow()
        assertTrue(transport.connected.isEmpty())
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.NothingNearby), c.state.value)
    }

    @Test
    fun aPeerSeenTwiceIsSyncedOnce() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other"), peer("z-other")))
        val c = controller()
        c.syncNow()
        assertEquals(1, roles.size)
    }

    @Test
    fun sessionsRunOneAfterTheOtherAndTheSummaryAddsThemUp() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("y-b"), peer("z-c")), arriving = listOf(NullChannel))
        sessionTimeMs = 1_000
        sessionResults += { report("y-b", added = 1) }
        sessionResults += { report("z-c", added = 2, deleted = 1) }
        sessionResults += { report("a-d", updated = 4) }
        val c = controller()
        c.syncNow()
        assertEquals(3, roles.size)
        assertEquals(1, maxRunning)
        val done = c.state.value as HouseholdUiState.Done
        assertEquals(3, done.summary.devices)
        assertEquals(3, done.summary.added)
        assertEquals(4, done.summary.updated)
        assertEquals(1, done.summary.deleted)
    }

    @Test
    fun theDevicesOfTheDoneStateComeFromTheStoreAfterTheSync() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        val c = controller()
        data.devices = listOf(HouseholdDevice("z-other", "Anna", 9L))
        c.syncNow()
        assertEquals(data.devices, (c.state.value as HouseholdUiState.Done).devices)
    }

    @Test
    fun budgetAlertsOfASessionAreHandedToTheNotifier() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        val event = dev.pfongkye.ideas.expenses.BudgetAlertEvent(
            dev.pfongkye.ideas.data.BudgetEntity(1, null, null, 1000),
            "2026-01", dev.pfongkye.ideas.expenses.BudgetLevel.OVER,
            dev.pfongkye.ideas.expenses.BudgetStatus(limit = 1000, spent = 1200),
        )
        sessionResults += { report("z-other").copy(alerts = listOf(event)) }
        val c = controller()
        c.syncNow()
        assertEquals(listOf(1), alertCalls)
    }

    @Test
    fun aFailedSessionDoesNotPostTheAlertsOfAnEarlierOne() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-one"), peer("z-two")))
        val event = dev.pfongkye.ideas.expenses.BudgetAlertEvent(
            dev.pfongkye.ideas.data.BudgetEntity(1, null, null, 1000),
            "2026-01", dev.pfongkye.ideas.expenses.BudgetLevel.OVER,
            dev.pfongkye.ideas.expenses.BudgetStatus(limit = 1000, spent = 1200),
        )
        sessionResults += { report("z-one").copy(alerts = listOf(event)) }
        sessionResults += failing(SyncError.Interrupted())
        controller().syncNow()
        assertEquals("the alert is posted once, not again after the failed session", listOf(1), alertCalls)
    }

    @Test
    fun leavingDuringASyncEndsTheSessionBeforeTheKeyIsForgotten() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionTimeMs = 20_000
        val c = controller()
        val sync = launch { c.syncNow() }
        testScheduler.advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, running.get())
        c.leave()
        sync.join()
        assertEquals(0, running.get())
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
        assertFalse(store.joined)
        assertEquals(1, data.leaves)
        assertTrue(transport.closed)
        assertTrue("the session was cancelled, not waited for", testScheduler.currentTime < 20_000)
    }

    @Test
    fun aSessionWithNoAlertsPostsNothing() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        val c = controller()
        c.syncNow()
        assertTrue(alertCalls.isEmpty())
    }

    private fun failing(error: SyncError): () -> SyncReport = { throw error }

    @Test
    fun eachSessionErrorHasItsOwnKind() = runTest {
        val cases = listOf(
            SyncError.WrongHousehold() to HouseholdErrorKind.WrongHousehold,
            SyncError.UnsupportedProtocol(1, 3) to HouseholdErrorKind.UnsupportedVersion,
            SyncError.AuthFailed() to HouseholdErrorKind.AuthFailed,
            SyncError.Interrupted(null) to HouseholdErrorKind.Interrupted,
            SyncError.Corrupt("x") to HouseholdErrorKind.Corrupt,
        )
        for ((error, kind) in cases) {
            store.create()
            transport = FakeTransport(found = listOf(peer("z-other")))
            roles.clear()
            sessionResults.clear()
            sessionResults += failing(error)
            val c = controller()
            c.syncNow()
            assertEquals(error.javaClass.simpleName, HouseholdUiState.Error(kind), c.state.value)
            assertTrue(transport.closed)
        }
    }

    @Test
    fun anUnexpectedExceptionIsAnInterruption() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionResults += { throw IllegalStateException("boom") }
        val c = controller()
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.Interrupted), c.state.value)
    }

    @Test
    fun aConnectionThatCannotBeOpenedIsAnInterruption() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")), connectError = IOException("no"))
        val c = controller()
        c.syncNow()
        assertEquals(HouseholdUiState.Error(HouseholdErrorKind.Interrupted), c.state.value)
        assertTrue(roles.isEmpty())
    }

    @Test
    fun oneFailedSessionDoesNotHideAnotherThatWorked() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("y-b"), peer("z-c")))
        sessionResults += failing(SyncError.AuthFailed())
        sessionResults += { report("z-c", added = 5) }
        val c = controller()
        c.syncNow()
        val done = c.state.value as HouseholdUiState.Done
        assertEquals(5, done.summary.added)
    }

    @Test
    fun aSecondTapWhileTheWindowIsOpenIsIgnored() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionTimeMs = 5_000
        val c = controller()
        val first = launch { c.syncNow() }
        runCurrent()
        c.syncNow()
        c.syncNow()
        first.join()
        assertEquals(1, transportsCreated)
        assertEquals(1, roles.size)
    }

    @Test
    fun cancellingReleasesTheRadioAndGoesBackToPaired() = runTest {
        store.create()
        val c = controller()
        val job: Job = launch { c.syncNow() }
        runCurrent()
        assertTrue(c.state.value is HouseholdUiState.Syncing)
        job.cancel()
        job.join()
        assertTrue(transport.closed)
        assertEquals(HouseholdUiState.Paired(emptyList()), c.state.value)
        // A new window can be started afterwards.
        c.syncNow()
        assertEquals(2, transportsCreated)
    }

    @Test
    fun leavingDuringASyncKeepsTheLeftState() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionTimeMs = 3_000
        val c = controller()
        val job = launch { c.syncNow() }
        runCurrent()
        c.leave()
        job.join()
        assertEquals(HouseholdUiState.NotSetUp, c.state.value)
    }

    @Test
    fun refreshDoesNotDisturbARunningSync() = runTest {
        store.create()
        val c = controller()
        val job = launch { c.syncNow() }
        runCurrent()
        c.refresh()
        assertTrue(c.state.value is HouseholdUiState.Syncing)
        job.join()
    }

    @Test
    fun theKeyCanNotBeChangedOrReplacedWhileSyncing() = runTest {
        store.create()
        val c = controller()
        val job = launch { c.syncNow() }
        runCurrent()
        c.rotateKey()
        c.join("garbage")
        c.createHousehold()
        assertTrue(c.state.value is HouseholdUiState.Syncing)
        job.join()
    }

    @Test
    fun theWaitingIsNotCutShortWhileASessionRuns() = runTest {
        store.create()
        transport = FakeTransport(found = listOf(peer("z-other")))
        sessionTimeMs = 60_000
        val c = controller(windowMs = 45_000)
        c.syncNow()
        assertTrue(c.state.value is HouseholdUiState.Done)
        // The window closes to new phones at 45 s; the running session is allowed to finish (60 s).
        assertEquals(60_000L, testScheduler.currentTime)
    }
}
