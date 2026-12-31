package dev.pfongkye.ideas.sync

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Base64

/** Sessions that must end early, and leave the databases as they were. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncSecurityTest {
    private lateinit var world: SyncWorld
    private lateinit var a: SyncDevice
    private lateinit var b: SyncDevice

    @Before
    fun setUp() {
        world = SyncWorld()
        a = world.device("A")
        b = world.device("B")
    }

    @After
    fun tearDown() = world.close()

    private suspend fun assertNothingApplied() {
        assertEquals(1, a.dao.expenseCount())
        assertEquals(1, b.dao.expenseCount())
        assertEquals(listOf("A only"), a.contents().map { it.split('|')[1] })
        assertEquals(listOf("B only"), b.contents().map { it.split('|')[1] })
        assertEquals(emptyList<Any>(), a.sync.heldRows())
        assertTrue(a.sync.records().size == 1 && b.sync.records().size == 1)
    }

    private suspend fun seed() {
        a.add("A only", amount = 111)
        b.add("B only", amount = 222, day = 20300)
    }

    @Test
    fun aSilentPeerThatConnectedIsDroppedAfterTheHandshakeDeadline() = runBlocking {
        seed()
        a.handshakeMs = 200
        val silent = object : SyncChannel {
            override suspend fun send(bytes: ByteArray) = Unit

            override suspend fun receive(): ByteArray? = kotlinx.coroutines.awaitCancellation()

            override fun close() = Unit
        }
        val started = System.currentTimeMillis()
        val result = runCatching { kotlinx.coroutines.withTimeout(5_000) { a.session().run(silent, SyncRole.RESPONDER) } }
        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is SyncError.Interrupted)
        assertTrue(System.currentTimeMillis() - started < 3_000)
    }

    @Test
    fun aPeerThatSaysHelloAndThenStaysSilentIsDroppedToo() = runBlocking {
        seed()
        a.handshakeMs = 200
        val hello = SyncCodec.encode(
            Hello(1, 1, b.deviceId, "B", "epoch-b", 0, SyncCrypto.householdTag(world.key), Base64.getEncoder().encodeToString(ByteArray(16) { 1 })),
        )
        val halfSilent = object : SyncChannel {
            var received = 0

            override suspend fun send(bytes: ByteArray) = Unit

            override suspend fun receive(): ByteArray? =
                if (received++ == 0) hello else kotlinx.coroutines.awaitCancellation()

            override fun close() = Unit
        }
        val result = runCatching { kotlinx.coroutines.withTimeout(5_000) { a.session().run(halfSilent, SyncRole.INITIATOR) } }
        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is SyncError.Interrupted)
    }

    @Test
    fun aPhoneWithAnUnknownProtocolIsRejectedByBothSides() = runBlocking {
        seed()
        b.protocol = 99
        b.minProtocol = 99
        val outcome = world.sync(a, b)
        for (p in listOf(a, b)) {
            val error = outcome.error(p)
            assertTrue("${p.name}: $error", error is SyncError.UnsupportedProtocol)
        }
        assertNothingApplied()
    }

    @Test
    fun aPhoneThatNeedsANewerProtocolThanOursIsRejected() = runBlocking {
        seed()
        b.protocol = 2
        b.minProtocol = 2
        val outcome = world.sync(a, b)
        assertTrue(outcome.error(a) is SyncError.UnsupportedProtocol)
        assertTrue(outcome.error(b) is SyncError.UnsupportedProtocol)
        assertNothingApplied()
    }

    @Test
    fun aNewerPhoneThatStillSpeaksOurProtocolIsAccepted() = runBlocking {
        seed()
        b.protocol = 2
        b.minProtocol = 1
        world.syncOk(a, b)
        assertEquals(2, a.dao.expenseCount())
        assertEquals(2, b.dao.expenseCount())
    }

    @Test
    fun anotherHouseholdKeyEndsWithWrongHouseholdOnBothSides() = runBlocking {
        seed()
        b.key = ByteArray(32) { 99 }
        val outcome = world.sync(a, b)
        assertTrue(outcome.error(a) is SyncError.WrongHousehold)
        assertTrue(outcome.error(b) is SyncError.WrongHousehold)
        assertNothingApplied()
        assertEquals(emptyList<Any>(), a.sync.peers())
        assertEquals(emptyList<Any>(), b.sync.peers())
    }

    /**
     * A peer written by hand: it shows [shownKey]'s tag and proves with [proofKey]. Returns what A sent to it, as raw
     * messages, and A's result.
     */
    private suspend fun handPeer(shownKey: ByteArray, proofKey: ByteArray): Pair<List<ByteArray>, Result<SyncReport>> = kotlinx.coroutines.coroutineScope {
        val (mine, theirs) = world.transport.link(a.name, "eve")
        val session = async { runCatching { a.session().run(mine, SyncRole.INITIATOR) } }
        val helloA = theirs.receive()!!
        val nonce = ByteArray(16) { 5 }
        val helloE = SyncCodec.encode(Hello(1, 1, "dev-eve", "Eve", "epoch-e", 0, SyncCrypto.householdTag(shownKey), Base64.getEncoder().encodeToString(nonce)))
        theirs.send(helloE)
        val nonceA = Base64.getDecoder().decode((SyncCodec.decode(helloA) as Hello).nonce)
        val transcript = SyncCrypto.transcript(helloA, helloE)
        theirs.send(SyncCodec.encode(Auth(Base64.getEncoder().encodeToString(SyncCrypto.authMac(proofKey, SyncRole.RESPONDER, nonceA, nonce, 1, transcript)))))
        val seen = mutableListOf(helloA)
        // A's Auth, then (only with the right key) its first sealed message; then the hand peer hangs up.
        while (seen.size < 3) seen += kotlinx.coroutines.withTimeoutOrNull(5_000) { theirs.receive() } ?: break
        theirs.close()
        val result = kotlinx.coroutines.withTimeout(10_000) { session.await() }
        seen to result
    }

    @Test
    fun aPeerThatShowsOurTagWithoutTheKeyFailsAuthBeforeAnyDataIsSent() = runBlocking {
        a.add("A only", amount = 111)
        val (seen, result) = handPeer(shownKey = world.key, proofKey = ByteArray(32) { 42 })
        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is SyncError.AuthFailed)
        // A said Hello and Auth, nothing sealed: no expense left the phone.
        assertEquals(2, seen.size)
        assertTrue(seen.all { SyncCodec.decode(it) is Hello || SyncCodec.decode(it) is Auth })
        assertEquals(1, a.dao.expenseCount())
        assertEquals(emptyList<Any>(), a.sync.peers())
    }

    @Test
    fun theSameHandWrittenPeerWithTheRightKeyIsAccepted() = runBlocking {
        a.add("A only", amount = 111)
        val (seen, result) = handPeer(shownKey = world.key, proofKey = world.key)
        // The hand written peer never says Bye, so A is interrupted when the link is cut, but it got past Auth and sealed its messages.
        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is SyncError.Interrupted)
        assertTrue("A went on to sealed messages: ${seen.size}", seen.size > 2)
        assertEquals(listOf("dev-eve"), a.sync.peers().map { it.deviceId })
    }

    @Test
    fun aChangedByteInASealedBatchIsRejectedAndNothingOfItIsApplied() = runBlocking {
        a.add("A only", amount = 111)
        a.add("A second", amount = 333, day = 20400)
        // A sends Hello, Auth, then Bye (B has nothing to pull from, so no Pull), then B's Pull gets the Batch: its fourth message.
        val outcome = world.sync(a, b, LinkFault(flipByte = Triple("A", 3, 7)))
        assertTrue("${outcome.of(b)}", outcome.error(b) is SyncError.Corrupt)
        assertEquals(0, b.dao.expenseCount())
        assertEquals(emptyList<Any>(), b.sync.records())
        assertEquals(2, a.dao.expenseCount())
        // The next, clean session works.
        world.syncOk(a, b)
        assertEquals(2, b.dao.expenseCount())
    }

    @Test
    fun aChangedByteInThePlainHelloEndsTheSessionWithoutData() = runBlocking {
        seed()
        for (offset in listOf(-3, -30, 12, 40)) {
            val outcome = world.sync(a, b, LinkFault(flipByte = Triple("A", 0, offset)))
            val errors = listOf(a, b).mapNotNull { outcome.of(it).exceptionOrNull() }
            assertTrue("offset $offset: $errors", errors.isNotEmpty())
            assertTrue("offset $offset: $errors", errors.all { it is SyncError.Corrupt || it is SyncError.AuthFailed || it is SyncError.Interrupted || it is SyncError.WrongHousehold })
            assertNothingApplied()
        }
    }
}
