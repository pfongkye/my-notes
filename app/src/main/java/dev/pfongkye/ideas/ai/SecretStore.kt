package dev.pfongkye.ideas.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretStore {
    fun get(provider: Provider): String?

    fun set(provider: Provider, value: String)

    fun clear(provider: Provider)

    fun has(provider: Provider): Boolean = !get(provider).isNullOrBlank()
}

/** For tests. */
class InMemorySecretStore(initial: Map<Provider, String> = emptyMap()) : SecretStore {
    private val values = initial.toMutableMap()

    override fun get(provider: Provider): String? = values[provider]

    override fun set(provider: Provider, value: String) {
        values[provider] = value
    }

    override fun clear(provider: Provider) {
        values.remove(provider)
    }
}

/**
 * Keeps API keys encrypted with an AES-256-GCM key that lives in the AndroidKeyStore and cannot
 * be exported. Ciphertext and IV are stored in a private preferences file that the backup rules
 * exclude. A key that cannot be decrypted (for example after the Keystore key was invalidated)
 * is treated as not set.
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun get(provider: Provider): String? {
        val stored = prefs.getString(prefKey(provider), null) ?: return null
        return try {
            val parts = stored.split(SEPARATOR)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val data = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    override fun set(provider: Provider, value: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        val data = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        prefs.edit { putString(prefKey(provider), "$iv$SEPARATOR$data") }
    }

    override fun clear(provider: Provider) {
        prefs.edit { remove(prefKey(provider)) }
    }

    private fun prefKey(provider: Provider) = "key_${provider.name.lowercase()}"

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "dev.pfongkye.ideas.secrets"
        const val PREFS_NAME = "secrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
        const val SEPARATOR = ":"
    }
}
