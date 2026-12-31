package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.ai.InMemorySecretStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HouseholdStoreTest {
    private val secrets = InMemorySecretStore()
    private val store = SecretHouseholdStore(secrets, defaultName = { "Pixel" })

    private fun qr(version: String = "1", key: ByteArray = ByteArray(32) { it.toByte() }) =
        "ideas-household://join?v=$version&k=${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}"

    @Test
    fun aNewStoreIsNotInAHousehold() {
        assertFalse(store.joined)
        assertNull(store.key())
        assertNull(store.qrText())
    }

    @Test
    fun createMakesA32ByteKeyAndAScannableQr() {
        val key = store.create()
        assertEquals(32, key.size)
        assertTrue(store.joined)
        assertArrayEquals(key, store.key())
        val other = SecretHouseholdStore(InMemorySecretStore(), defaultName = { "Other" })
        assertEquals(JoinResult.Joined, other.join(store.qrText()!!))
        assertArrayEquals(key, other.key())
    }

    @Test
    fun theQrTextHasTheDocumentedShape() {
        store.create()
        val text = store.qrText()!!
        assertTrue(text, text.startsWith("ideas-household://join?v=1&k="))
        assertFalse(text.endsWith("=")) // no base64 padding
    }

    @Test
    fun joinStoresTheKeyOfTheQr() {
        val key = ByteArray(32) { (it * 3).toByte() }
        assertEquals(JoinResult.Joined, store.join(qr(key = key)))
        assertArrayEquals(key, store.key())
    }

    @Test
    fun joinAcceptsSurroundingWhitespace() {
        assertEquals(JoinResult.Joined, store.join("  ${qr()}\n"))
    }

    @Test
    fun joinRejectsMalformedTextAndKeepsTheOldKey() {
        val before = store.create()
        for (text in listOf("", "hello", "https://example.com", "ideas-household://join", "ideas-household://join?v=1", "ideas-household://join?v=1&k=%%%", "ideas-household://other?v=1&k=AAAA", "ideas-household://join?k=AAAA")) {
            assertEquals(text, JoinResult.Malformed, store.join(text))
        }
        assertArrayEquals(before, store.key())
    }

    @Test
    fun joinRejectsAnotherVersion() {
        assertEquals(JoinResult.UnsupportedVersion, store.join(qr(version = "2")))
        assertFalse(store.joined)
    }

    @Test
    fun joinRejectsAKeyOfTheWrongLength() {
        assertEquals(JoinResult.BadKey, store.join(qr(key = ByteArray(16))))
        assertEquals(JoinResult.BadKey, store.join(qr(key = ByteArray(33))))
        assertFalse(store.joined)
    }

    @Test
    fun leaveForgetsTheKeyButKeepsTheDeviceId() {
        store.create()
        val id = store.deviceId()
        store.leave()
        assertFalse(store.joined)
        assertNull(secrets.getNamed("household_key"))
        assertEquals(id, store.deviceId())
    }

    @Test
    fun rotateGivesANewKeyAndKeepsTheDeviceId() {
        val first = store.create()
        val id = store.deviceId()
        val second = store.rotate()
        assertFalse(first.contentEquals(second))
        assertArrayEquals(second, store.key())
        assertEquals(id, store.deviceId())
        assertNotEquals(SyncCrypto.householdTag(first), SyncCrypto.householdTag(second))
    }

    @Test
    fun theDeviceIdIsStableAndTheNameDefaultsToTheModel() {
        assertEquals(store.deviceId(), store.deviceId())
        assertEquals("Pixel", store.deviceName())
        assertEquals(store.deviceId(), SecretHouseholdStore(secrets, defaultName = { "x" }).deviceId())
    }

    @Test
    fun aDamagedStoredKeyCountsAsNoHousehold() {
        secrets.setNamed("household_key", "not base64 !!")
        assertFalse(store.joined)
        secrets.setNamed("household_key", Base64.getEncoder().encodeToString(ByteArray(8)))
        assertFalse(store.joined)
    }
}
