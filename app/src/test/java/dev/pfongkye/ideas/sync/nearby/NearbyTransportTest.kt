package dev.pfongkye.ideas.sync.nearby

import dev.pfongkye.ideas.sync.PeerEndpoint
import dev.pfongkye.ideas.sync.SyncChannel
import dev.pfongkye.ideas.sync.SyncEndpointName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** Two fake radios wired together; the real Nearby classes are out of reach without a device. */
private class FakeRadio {
    val clients = mutableListOf<FakeClient>()

    inner class FakeClient(val id: String) : NearbyClient {
        var listener: NearbyListener? = null
        var advertisedName: String? = null
        var discovering = false
        val accepted = mutableSetOf<String>()
        val calls = mutableListOf<String>()
        var failAdvertising = false
        var silentRequests = false
        var swapNext = false
        private var held: Pair<String, ByteArray>? = null

        init {
            clients += this
        }

        private fun other(endpointId: String) = clients.first { it.id == endpointId }

        override fun bind(listener: NearbyListener) {
            this.listener = listener
        }

        override suspend fun startAdvertising(name: String) {
            calls += "advertise"
            if (failAdvertising) throw IOException("radio off")
            advertisedName = name
            clients.filter { it !== this && it.discovering }.forEach { it.listener?.onEndpointFound(id, name) }
        }

        override suspend fun startDiscovery() {
            calls += "discover"
            discovering = true
            clients.filter { it !== this && it.advertisedName != null }.forEach { listener?.onEndpointFound(it.id, it.advertisedName!!) }
        }

        override suspend fun requestConnection(name: String, endpointId: String) {
            calls += "request $endpointId"
            if (silentRequests) return
            val target = other(endpointId)
            target.listener?.onConnectionInitiated(id, name)
            listener?.onConnectionInitiated(endpointId, target.advertisedName!!)
        }

        override suspend fun accept(endpointId: String) {
            calls += "accept $endpointId"
            accepted += endpointId
            val peer = other(endpointId)
            if (id in peer.accepted) {
                listener?.onConnectionResult(endpointId, true)
                peer.listener?.onConnectionResult(id, true)
            }
        }

        override suspend fun reject(endpointId: String) {
            calls += "reject $endpointId"
            listener?.onConnectionResult(endpointId, false)
            other(endpointId).listener?.onConnectionResult(id, false)
        }

        override suspend fun sendBytes(endpointId: String, bytes: ByteArray) {
            val peer = other(endpointId)
            if (swapNext) {
                swapNext = false
                held = endpointId to bytes
                return
            }
            peer.listener?.onPayload(id, bytes)
            held?.let { (to, late) -> held = null; other(to).listener?.onPayload(id, late) }
        }

        override fun disconnect(endpointId: String) {
            calls += "disconnect $endpointId"
            other(endpointId).listener?.onDisconnected(id)
        }

        override fun stopAll() {
            calls += "stopAll"
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NearbyTransportTest {
    private val tag = "aaaaaaaaaaaaaaaa"

    private fun TestScope.transport(
        client: NearbyClient,
        deviceId: String,
        householdTag: String = tag,
        idleMs: Long = 60_000,
        connectMs: Long = 15_000,
    ) = NearbyTransport(
        client, householdTag, deviceId,
        CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler)),
        connectTimeoutMs = connectMs, idleTimeoutMs = idleMs,
    )

    /** Connects phone "a" to phone "b" and returns both ends. */
    private suspend fun TestScope.pair(radio: FakeRadio, idleMs: Long = 60_000): Triple<NearbyTransport, NearbyTransport, Pair<SyncChannel, SyncChannel>> {
        val a = transport(radio.clients[0], "a", idleMs = idleMs)
        val b = transport(radio.clients[1], "b", idleMs = idleMs)
        b.open()
        a.open()
        val peer = a.peers().first()
        val mine = a.connect(peer)
        val theirs = b.incoming().first()
        return Triple(a, b, mine to theirs)
    }

    @Test
    fun onlyPhonesOfTheSameHouseholdAreReported() = runTest {
        val radio = FakeRadio()
        val client = radio.FakeClient("ep-a")
        val a = transport(client, "a")
        val other = radio.FakeClient("ep-other")
        val stranger = radio.FakeClient("ep-stranger")
        val me = radio.FakeClient("ep-me")
        a.open()
        other.advertisedName = SyncEndpointName.of(tag, "b")
        stranger.advertisedName = SyncEndpointName.of("bbbbbbbbbbbbbbbb", "c")
        me.advertisedName = SyncEndpointName.of(tag, "a")
        client.listener!!.apply {
            onEndpointFound("ep-stranger", stranger.advertisedName!!)
            onEndpointFound("ep-garbage", "no-dot-here")
            onEndpointFound("ep-me", me.advertisedName!!)
            onEndpointFound("ep-other", other.advertisedName!!)
            onEndpointFound("ep-other", other.advertisedName!!)
        }
        a.close()
        assertEquals(listOf(PeerEndpoint("ep-other", "$tag.b")), a.peers().toList())
    }

    @Test
    fun openStartsAdvertisingWithTheTagAndDeviceIdThenDiscovery() = runTest {
        val radio = FakeRadio()
        val client = radio.FakeClient("ep-a")
        transport(client, "a").open()
        assertEquals(listOf("advertise", "discover"), client.calls)
        assertEquals("$tag.a", client.advertisedName)
    }

    @Test
    fun aFailedOpenStopsWhatStartedAndThrows() = runTest {
        val radio = FakeRadio()
        val client = radio.FakeClient("ep-a").apply { failAdvertising = true }
        try {
            transport(client, "a").open()
            fail("expected an IOException")
        } catch (e: IOException) {
            assertEquals("radio off", e.message)
        }
        assertTrue(client.calls.contains("stopAll"))
    }

    @Test
    fun twoPhonesConnectAndExchangeMessagesInBothDirections() = runTest {
        val radio = FakeRadio()
        radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (_, _, ends) = pair(radio)
        val (mine, theirs) = ends
        mine.send(byteArrayOf(1, 2, 3))
        mine.send(byteArrayOf(4))
        theirs.send(byteArrayOf(9))
        assertArrayEquals(byteArrayOf(1, 2, 3), theirs.receive())
        assertArrayEquals(byteArrayOf(4), theirs.receive())
        assertArrayEquals(byteArrayOf(9), mine.receive())
    }

    @Test
    fun framesThatArriveOutOfOrderAreDeliveredInOrder() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (_, _, ends) = pair(radio)
        val (mine, theirs) = ends
        a.swapNext = true
        mine.send(byteArrayOf(1))
        mine.send(byteArrayOf(2))
        mine.send(byteArrayOf(3))
        assertArrayEquals(byteArrayOf(1), theirs.receive())
        assertArrayEquals(byteArrayOf(2), theirs.receive())
        assertArrayEquals(byteArrayOf(3), theirs.receive())
    }

    @Test
    fun aMessageThatDoesNotFitOnePayloadIsRefused() = runTest {
        val radio = FakeRadio()
        radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (_, _, ends) = pair(radio)
        ends.first.send(ByteArray(NearbyTransport.MAX_FRAME - 4))
        try {
            ends.first.send(ByteArray(NearbyTransport.MAX_FRAME - 3))
            fail("expected an IOException")
        } catch (_: IOException) {
        }
    }

    @Test
    fun closingOneEndLetsTheOtherReadWhatWasSentThenNull() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (_, _, ends) = pair(radio)
        val (mine, theirs) = ends
        mine.send(byteArrayOf(7))
        mine.close()
        mine.close()
        assertEquals(1, a.calls.count { it == "disconnect ep-b" })
        assertArrayEquals(byteArrayOf(7), theirs.receive())
        assertNull(theirs.receive())
        try {
            theirs.send(byteArrayOf(1))
            fail("expected an IOException")
        } catch (_: IOException) {
        }
    }

    @Test
    fun aSilentLinkEndsReceiveWithNullAfterTheIdleTimeout() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (_, _, ends) = pair(radio, idleMs = 5_000)
        assertNull(ends.first.receive())
        assertEquals(5_000, testScheduler.currentTime)
        assertTrue(a.calls.contains("disconnect ep-b"))
    }

    @Test
    fun aConnectionOfAnotherHouseholdIsRejected() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        val x = radio.FakeClient("ep-x")
        val ta = transport(a, "a")
        ta.open()
        a.listener!!.onConnectionInitiated("ep-x", SyncEndpointName.of("bbbbbbbbbbbbbbbb", "x"))
        assertTrue(a.calls.contains("reject ep-x"))
        assertTrue(x.calls.isEmpty())
    }

    @Test
    fun aConnectionThatNeverAnswersTimesOutAndALateResultIsDropped() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a").apply { silentRequests = true }
        radio.FakeClient("ep-b")
        val ta = transport(a, "a", connectMs = 3_000)
        ta.open()
        try {
            ta.connect(PeerEndpoint("ep-b", "$tag.b"))
            fail("expected an IOException")
        } catch (e: IOException) {
            assertEquals("Connection timed out", e.message)
        }
        assertEquals(3_000, testScheduler.currentTime)
        assertTrue(a.calls.contains("disconnect ep-b"))
        a.calls.clear()
        a.listener!!.onConnectionResult("ep-b", true)
        assertEquals(listOf("disconnect ep-b"), a.calls)
    }

    @Test
    fun aRefusedConnectionFailsConnect() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        val b = radio.FakeClient("ep-b")
        val ta = transport(a, "a")
        val tb = transport(b, "b", householdTag = "bbbbbbbbbbbbbbbb")
        tb.open()
        ta.open()
        try {
            ta.connect(PeerEndpoint("ep-b", "$tag.b"))
            fail("expected an IOException")
        } catch (e: IOException) {
            assertTrue(e.message, e.message!!.contains("refused") || e.message!!.contains("rejected"))
        }
    }

    @Test
    fun closeStopsEverythingAndEndsTheFlows() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val (ta, _, ends) = pair(radio)
        ta.close()
        ta.close()
        assertEquals(1, a.calls.count { it == "stopAll" })
        assertNull(ends.first.receive())
        assertEquals(emptyList<PeerEndpoint>(), ta.peers().toList())
        assertEquals(emptyList<SyncChannel>(), ta.incoming().toList())
        try {
            ta.connect(PeerEndpoint("ep-b", "$tag.b"))
            fail("expected an IOException")
        } catch (_: IOException) {
        }
    }

    @Test
    fun payloadsOfAnUnknownEndpointAreIgnored() = runTest {
        val radio = FakeRadio()
        val a = radio.FakeClient("ep-a")
        radio.FakeClient("ep-b")
        val ta = transport(a, "a")
        ta.open()
        a.listener!!.onPayload("ep-nobody", byteArrayOf(0, 0, 0, 0, 1))
        advanceTimeBy(1)
    }
}
