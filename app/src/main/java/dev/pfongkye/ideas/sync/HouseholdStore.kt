package dev.pfongkye.ideas.sync

import dev.pfongkye.ideas.ai.SecretStore
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID

/** What reading a scanned QR text gave. Only [Joined] changed anything. */
enum class JoinResult {
    Joined,

    /** Not one of our QR codes (another scheme, no key, bad base64). */
    Malformed,

    /** One of ours, but made by a newer app: its version is not 1. */
    UnsupportedVersion,

    /** One of ours, but the key is not 32 bytes. */
    BadKey,
}

/**
 * The household secret and this phone's identity. The key is the only thing that lets a phone into the household, so it
 * is kept in the [SecretStore] (Android Keystore, outside Room, outside every backup) and nowhere else.
 */
interface HouseholdStore {
    /** True once this phone created or joined a household. */
    val joined: Boolean

    /** The household key, or null when not in a household. */
    fun key(): ByteArray?

    /** This phone's id: random, created on first use, kept until the app data is cleared. */
    fun deviceId(): String

    /** The name other phones show for this phone. */
    fun deviceName(): String

    /** Starts a household with a new random key (replacing any previous one) and returns it. */
    fun create(): ByteArray

    /** Joins the household of the QR [text]. Leaves the stored key alone unless the result is [JoinResult.Joined]. */
    fun join(text: String): JoinResult

    /** The text of the QR code that lets another phone join, or null when not in a household. */
    fun qrText(): String?

    /** Forgets the key. The device id stays, so rejoining keeps this phone's identity. */
    fun leave()

    /** Replaces the key by a new random one, keeping the device id, and returns it. Other phones must scan again. */
    fun rotate(): ByteArray

    companion object {
        const val KEY_LENGTH = 32
        const val QR_PREFIX = "ideas-household://join"
        const val QR_VERSION = "1"

        /** The QR text for [key]. The key is base64url without padding, which needs no escaping in a URI. */
        fun qrOf(key: ByteArray): String =
            "$QR_PREFIX?v=$QR_VERSION&k=${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}"
    }
}

/** [HouseholdStore] on a [SecretStore]. [defaultName] names a phone that was never named, for example the device model. */
class SecretHouseholdStore(
    private val secrets: SecretStore,
    private val defaultName: () -> String,
    private val random: SecureRandom = SecureRandom(),
) : HouseholdStore {
    override val joined: Boolean get() = key() != null

    override fun key(): ByteArray? {
        val stored = secrets.getNamed(KEY) ?: return null
        val bytes = runCatching { Base64.getDecoder().decode(stored) }.getOrNull()
        return bytes?.takeIf { it.size == HouseholdStore.KEY_LENGTH }
    }

    override fun deviceId(): String {
        secrets.getNamed(DEVICE_ID)?.takeIf { it.isNotBlank() }?.let { return it }
        return UUID.randomUUID().toString().also { secrets.setNamed(DEVICE_ID, it) }
    }

    override fun deviceName(): String = secrets.getNamed(DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: defaultName()

    override fun create(): ByteArray = newKey().also(::store)

    override fun rotate(): ByteArray = newKey().also(::store)

    override fun join(text: String): JoinResult {
        val trimmed = text.trim()
        if (!trimmed.startsWith(HouseholdStore.QR_PREFIX + "?")) return JoinResult.Malformed
        val query = trimmed.substring(HouseholdStore.QR_PREFIX.length + 1)
        val params = query.split('&').mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) null else part.substring(0, at) to part.substring(at + 1)
        }.toMap()
        if (params["v"] != HouseholdStore.QR_VERSION) return if (params["v"] == null) JoinResult.Malformed else JoinResult.UnsupportedVersion
        val encoded = params["k"] ?: return JoinResult.Malformed
        val key = runCatching { Base64.getUrlDecoder().decode(encoded) }.getOrNull() ?: return JoinResult.Malformed
        if (key.size != HouseholdStore.KEY_LENGTH) return JoinResult.BadKey
        store(key)
        return JoinResult.Joined
    }

    override fun qrText(): String? = key()?.let(HouseholdStore::qrOf)

    override fun leave() = secrets.clearNamed(KEY)

    private fun newKey(): ByteArray = ByteArray(HouseholdStore.KEY_LENGTH).also(random::nextBytes)

    private fun store(key: ByteArray) {
        // Make sure the id exists before the first sync, so it never changes after a key was stored.
        deviceId()
        secrets.setNamed(KEY, Base64.getEncoder().encodeToString(key))
    }

    private companion object {
        const val KEY = "household_key"
        const val DEVICE_ID = "household_device_id"
        const val DEVICE_NAME = "household_device_name"
    }
}
