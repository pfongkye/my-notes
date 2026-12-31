package dev.pfongkye.ideas.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SyncCryptoTest {
    private fun hex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private val key = ByteArray(32) { it.toByte() }
    private val nonceA = ByteArray(16) { 1 }
    private val nonceB = ByteArray(16) { 2 }

    @Test
    fun hkdfMatchesRfc5869TestCase1() {
        val okm = SyncCrypto.hkdf(
            ikm = ByteArray(22) { 0x0b },
            salt = hex("000102030405060708090a0b0c"),
            info = hex("f0f1f2f3f4f5f6f7f8f9"),
            length = 42,
        )
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.hex())
    }

    @Test
    fun hkdfMatchesRfc5869TestCase3WithEmptySaltAndInfo() {
        val okm = SyncCrypto.hkdf(ikm = ByteArray(22) { 0x0b }, salt = ByteArray(0), info = ByteArray(0), length = 42)
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8", okm.hex())
    }

    @Test
    fun hmacMatchesRfc4231TestCases1And2() {
        assertEquals(
            "b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7",
            SyncCrypto.hmac(ByteArray(20) { 0x0b }, "Hi There".toByteArray()).hex(),
        )
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            SyncCrypto.hmac("Jefe".toByteArray(), "what do ya want for nothing?".toByteArray()).hex(),
        )
    }

    @Test
    fun theTagIsStableShortAndDependsOnTheKey() {
        val tag = SyncCrypto.householdTag(key)
        assertEquals(16, tag.length)
        assertEquals(tag, SyncCrypto.householdTag(key.copyOf()))
        assertEquals(SyncCrypto.hmac(key, "ideas-household-tag".toByteArray()).copyOf(8).hex(), tag)
        assertNotEquals(tag, SyncCrypto.householdTag(ByteArray(32) { 9 }))
    }

    @Test
    fun theProofDependsOnEveryInputAndOnTheRole() {
        val t = ByteArray(32) { 5 }
        val base = SyncCrypto.authMac(key, SyncRole.INITIATOR, nonceA, nonceB, 1, t)
        assertArrayEquals(base, SyncCrypto.authMac(key, SyncRole.INITIATOR, nonceA, nonceB, 1, t))
        val others = listOf(
            SyncCrypto.authMac(key, SyncRole.RESPONDER, nonceA, nonceB, 1, t),
            SyncCrypto.authMac(key, SyncRole.INITIATOR, nonceB, nonceA, 1, t),
            SyncCrypto.authMac(key, SyncRole.INITIATOR, nonceA, nonceB, 2, t),
            SyncCrypto.authMac(key, SyncRole.INITIATOR, nonceA, nonceB, 1, ByteArray(32) { 6 }),
            SyncCrypto.authMac(ByteArray(32) { 7 }, SyncRole.INITIATOR, nonceA, nonceB, 1, t),
        )
        for (other in others) assertFalse(SyncCrypto.equal(base, other))
    }

    private fun pair(sessionKey: ByteArray = SyncCrypto.sessionKey(key, nonceA, nonceB)) =
        SyncCipher(sessionKey, SyncRole.INITIATOR) to SyncCipher(sessionKey, SyncRole.RESPONDER)

    private fun assertCorrupt(block: () -> Unit) {
        try {
            block()
            fail("expected Corrupt")
        } catch (_: SyncError.Corrupt) {
        }
    }

    @Test
    fun framesRoundTripInBothDirectionsAndCompressBigOnes() {
        val (a, b) = pair()
        val small = "hi".toByteArray()
        val big = ("x".repeat(100) + "y".repeat(2000)).toByteArray()
        val f1 = a.seal(small)
        val f2 = a.seal(big)
        assertTrue("big payload is compressed", f2.size < big.size / 2)
        assertArrayEquals(small, b.open(f1))
        assertArrayEquals(big, b.open(f2))
        assertArrayEquals(small, a.open(b.seal(small)))
    }

    @Test
    fun theSessionKeyDiffersPerSessionAndPerKey() {
        val k1 = SyncCrypto.sessionKey(key, nonceA, nonceB)
        assertEquals(32, k1.size)
        assertFalse(SyncCrypto.equal(k1, SyncCrypto.sessionKey(key, nonceB, nonceA)))
        assertFalse(SyncCrypto.equal(k1, SyncCrypto.sessionKey(ByteArray(32) { 3 }, nonceA, nonceB)))
    }

    @Test
    fun aChangedByteIsRejected() {
        val (a, b) = pair()
        val frame = a.seal("payload".toByteArray())
        frame[frame.size / 2] = (frame[frame.size / 2].toInt() xor 1).toByte()
        assertCorrupt { b.open(frame) }
    }

    @Test
    fun aReplayedFrameIsRejected() {
        val (a, b) = pair()
        val frame = a.seal("one".toByteArray())
        b.open(frame)
        assertCorrupt { b.open(frame) }
    }

    @Test
    fun reorderedFramesAreRejected() {
        val (a, b) = pair()
        val first = a.seal("one".toByteArray())
        val second = a.seal("two".toByteArray())
        assertCorrupt { b.open(second) }
        // a failed open does not consume a counter, but the session is over anyway: the first frame still opens.
        assertArrayEquals("one".toByteArray(), b.open(first))
    }

    @Test
    fun aDroppedFrameIsDetectedByTheNextOne() {
        val (a, b) = pair()
        a.seal("lost".toByteArray())
        val second = a.seal("two".toByteArray())
        assertCorrupt { b.open(second) }
    }

    @Test
    fun aReflectedFrameIsRejected() {
        val (a, _) = pair()
        val frame = a.seal("mine".toByteArray())
        assertCorrupt { a.open(frame) }
    }

    @Test
    fun anotherKeyCannotOpenAFrame() {
        val a = SyncCipher(SyncCrypto.sessionKey(key, nonceA, nonceB), SyncRole.INITIATOR)
        val eve = SyncCipher(SyncCrypto.sessionKey(ByteArray(32) { 9 }, nonceA, nonceB), SyncRole.RESPONDER)
        assertCorrupt { eve.open(a.seal("secret".toByteArray())) }
    }

    @Test
    fun aDecompressionBombIsStopped() {
        val sessionKey = SyncCrypto.sessionKey(key, nonceA, nonceB)
        val a = SyncCipher(sessionKey, SyncRole.INITIATOR, maxMessage = 1_000_000_000)
        val b = SyncCipher(sessionKey, SyncRole.RESPONDER, maxMessage = 10_000)
        assertCorrupt { b.open(a.seal(ByteArray(200_000))) }
    }

    @Test
    fun theNonceNeverRepeatsForDifferentFramesOfTheSameText() {
        val (a, _) = pair()
        assertFalse(a.seal("same".toByteArray()).contentEquals(a.seal("same".toByteArray())))
    }
}
