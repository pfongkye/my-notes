package dev.pfongkye.ideas.profile

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the profile bytes. The result of [encrypt] is self contained (IV included). */
interface ProfileCrypto {
    fun encrypt(plain: ByteArray): ByteArray

    /** Throws when [data] cannot be decrypted (wrong key, tampering, truncation). */
    fun decrypt(data: ByteArray): ByteArray
}

/** For tests: reversible and not secret. Fails on data it did not produce. */
class FakeProfileCrypto : ProfileCrypto {
    override fun encrypt(plain: ByteArray): ByteArray = MAGIC + plain.reversedArray()

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size >= MAGIC.size && data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "not fake ciphertext" }
        return data.copyOfRange(MAGIC.size, data.size).reversedArray()
    }

    private companion object {
        val MAGIC = "FAKE".toByteArray()
    }
}

/**
 * AES-256-GCM with a key in the AndroidKeyStore that cannot be exported, like [dev.pfongkye.ideas.ai.KeystoreSecretStore].
 * Output layout: 12 byte IV, then ciphertext with the GCM tag.
 */
class KeystoreProfileCrypto : ProfileCrypto {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(data: ByteArray): ByteArray {
        require(data.size > IV_BYTES) { "too short" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, data, 0, IV_BYTES))
        return cipher.doFinal(data, IV_BYTES, data.size - IV_BYTES)
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dev.pfongkye.ideas.profile"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val IV_BYTES = 12
    }
}
