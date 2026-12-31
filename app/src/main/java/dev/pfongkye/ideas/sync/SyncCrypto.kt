package dev.pfongkye.ideas.sync

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The two sides of a session: who opened the connection and who accepted it. Their messages never look alike. */
enum class SyncRole(val wire: String, val direction: Int) {
    INITIATOR("initiator", 0),
    RESPONDER("responder", 1),
    ;

    val other: SyncRole get() = if (this == INITIATOR) RESPONDER else INITIATOR
}

/**
 * The cryptography of a household, from `javax.crypto` only. The household key (32 random bytes) never travels. What
 * travels is a tag (to tell households apart), a proof that the other phone has the key, and messages sealed with a
 * key made for this session.
 */
object SyncCrypto {
    private const val HMAC = "HmacSHA256"
    private const val TAG_LABEL = "ideas-household-tag"
    private const val INFO = "ideas-household-v1"

    fun hmac(key: ByteArray, data: ByteArray): ByteArray = Mac.getInstance(HMAC).run {
        init(SecretKeySpec(key, HMAC))
        doFinal(data)
    }

    /** The first 8 bytes of HMAC-SHA256(key, "ideas-household-tag") in hex. Public by design: it names a household. */
    fun householdTag(key: ByteArray): String = hmac(key, TAG_LABEL.toByteArray()).copyOf(8).toHex()

    /** HKDF-SHA256 (RFC 5869): extract with [salt], expand with [info] to [length] bytes. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..255 * 32) { "invalid length" }
        val prk = hmac(if (salt.isEmpty()) ByteArray(32) else salt, ikm)
        val out = ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            block = hmac(prk, block + info + byteArrayOf(counter.toByte()))
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    /** The session key: both nonces are the salt, so every session has its own key even with the same household key. */
    fun sessionKey(key: ByteArray, nonceInitiator: ByteArray, nonceResponder: ByteArray): ByteArray =
        hkdf(key, nonceInitiator + nonceResponder, INFO.toByteArray(), 32)

    /**
     * The proof of [role]: HMAC-SHA256(key, "auth" || role || nonceInitiator || nonceResponder || protocol), plus the
     * [transcript] (a hash of both Hello messages as sent), so an attacker in the middle cannot change the epoch, the
     * device id or any other Hello field without failing the proof. Every part is length-prefixed. The role is in it,
     * so a proof cannot be reflected back to its sender.
     */
    fun authMac(key: ByteArray, role: SyncRole, nonceInitiator: ByteArray, nonceResponder: ByteArray, protocol: Int, transcript: ByteArray): ByteArray =
        hmac(
            key,
            frame("auth".toByteArray(), role.wire.toByteArray(), nonceInitiator, nonceResponder, ByteBuffer.allocate(4).putInt(protocol).array(), transcript),
        )

    /** SHA-256 of the two Hello messages exactly as they travelled, initiator first. */
    fun transcript(helloInitiator: ByteArray, helloResponder: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(frame(helloInitiator, helloResponder))

    /** Constant-time comparison. */
    fun equal(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    private fun frame(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            out.write(ByteBuffer.allocate(4).putInt(part.size).array())
            out.write(part)
        }
        return out.toByteArray()
    }

    internal fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    /** @throws SyncError.Corrupt when the result would exceed [limit] bytes, which stops a decompression bomb. */
    internal fun gunzip(data: ByteArray, limit: Int): ByteArray {
        try {
            GZIPInputStream(ByteArrayInputStream(data)).use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > limit) throw SyncError.Corrupt("message too large")
                }
                return out.toByteArray()
            }
        } catch (e: java.io.IOException) {
            throw SyncError.Corrupt("unreadable compression", e)
        }
    }

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}

/**
 * Seals and opens the messages of one session, for one side. Each message is compressed when that makes it smaller (a
 * leading byte says whether), then encrypted with AES-256-GCM under the session key.
 *
 * The 12 byte GCM nonce is 4 bytes of direction and 8 bytes of message counter, and the same 12 bytes are the
 * authenticated data. The counter is not sent: each side counts the messages it sealed and opened. A message that was
 * replayed, moved, dropped or sent back to its author is then opened with the wrong counter or direction and fails
 * authentication, which ends the session. Never reuse a nonce: one cipher object per session and direction.
 */
class SyncCipher(sessionKey: ByteArray, private val role: SyncRole, private val maxMessage: Int = SyncProtocol.MAX_MESSAGE) {
    private val key = SecretKeySpec(sessionKey, "AES")
    private var sent = 0L
    private var received = 0L

    fun seal(plain: ByteArray): ByteArray {
        val packed = if (plain.size >= COMPRESS_FROM) SyncCrypto.gzip(plain).takeIf { it.size < plain.size } else null
        val body = if (packed != null) byteArrayOf(1) + packed else byteArrayOf(0) + plain
        val nonce = nonce(role.direction, sent++)
        return cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(body)
    }

    /** @throws SyncError.Corrupt when the frame was changed, repeated, reordered, reflected or made with another key. */
    fun open(frame: ByteArray): ByteArray {
        val body = try {
            cipher(Cipher.DECRYPT_MODE, nonce(role.other.direction, received)).doFinal(frame)
        } catch (e: GeneralSecurityException) {
            throw SyncError.Corrupt("authentication failed", e)
        }
        received++
        if (body.isEmpty()) throw SyncError.Corrupt("empty message")
        val content = body.copyOfRange(1, body.size)
        return when (body[0].toInt()) {
            0 -> content.also { if (it.size > maxMessage) throw SyncError.Corrupt("message too large") }
            1 -> SyncCrypto.gunzip(content, maxMessage)
            else -> throw SyncError.Corrupt("unknown framing")
        }
    }

    private fun nonce(direction: Int, counter: Long): ByteArray = ByteBuffer.allocate(12).putInt(direction).putLong(counter).array()

    private fun cipher(mode: Int, nonce: ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce))
        updateAAD(nonce)
    }

    private companion object {
        /** Below this size compression cannot pay for its header. */
        const val COMPRESS_FROM = 128
    }
}
