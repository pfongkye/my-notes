package dev.pfongkye.ideas.expenses.bank

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.cert.Certificate
import java.util.Base64
import java.util.Date
import javax.security.auth.x500.X500Principal

/** Signs bytes with the application's RSA private key. Behind an interface so tests sign with a software key. */
interface JwtSigner {
    /** SHA256withRSA (PKCS#1 v1.5) signature of [data]. */
    fun sign(data: ByteArray): ByteArray
}

/** The key pair side of the setup screen: make it, show its certificate, delete it. */
interface BankKeys {
    fun hasKey(): Boolean

    /** Creates the key pair when there is none. Returns the certificate as PEM. */
    fun ensureKey(): String

    /** The certificate PEM of the existing key, or null when there is none or it cannot be read. */
    fun certificate(): String?

    fun deleteKey()
}

/**
 * Builds the RS256 token Enable Banking asks for on every call: header `{typ, alg, kid}` where `kid` is the application
 * id, and claims `iss`, `aud`, `iat`, `exp`. The token is made for each request batch and never stored or logged.
 */
object EnableBankingJwt {
    const val ISSUER = "enablebanking.com"
    const val AUDIENCE = "api.enablebanking.com"

    /** The API refuses a token that lives longer than one hour. */
    const val MAX_TTL_SECONDS = 3600L

    /** Shorter than the maximum, so a slow clock on the phone does not push `exp` over the limit. */
    const val DEFAULT_TTL_SECONDS = 3000L

    private val encoder = Base64.getUrlEncoder().withoutPadding()

    fun build(applicationId: String, signer: JwtSigner, nowSeconds: Long, ttlSeconds: Long = DEFAULT_TTL_SECONDS): String {
        require(ttlSeconds in 1..MAX_TTL_SECONDS) { "Token lifetime must be between 1 second and 1 hour" }
        val header = """{"typ":"JWT","alg":"RS256","kid":${quote(applicationId)}}"""
        val claims = """{"iss":"$ISSUER","aud":"$AUDIENCE","iat":$nowSeconds,"exp":${nowSeconds + ttlSeconds}}"""
        val signingInput = b64(header.toByteArray()) + "." + b64(claims.toByteArray())
        return signingInput + "." + b64(signer.sign(signingInput.toByteArray(Charsets.US_ASCII)))
    }

    private fun b64(bytes: ByteArray): String = encoder.encodeToString(bytes)

    private fun quote(value: String): String =
        kotlinx.serialization.json.JsonPrimitive(value).toString()
}

/**
 * The RSA key pair of this install. The private key is generated inside the AndroidKeyStore and can only sign: it is
 * never exported, so it cannot leak through a backup or a log. Only the self-signed certificate is exported (PEM), which
 * the user uploads in the Enable Banking console when registering the application.
 *
 * Not covered by unit tests: Robolectric has no AndroidKeyStore provider, so key generation, signing and the certificate
 * export only run on a device. The token layout and the signature check are tested with a software key through [JwtSigner].
 */
class KeystoreJwtSigner(private val alias: String = DEFAULT_ALIAS) : JwtSigner, BankKeys {
    override fun hasKey(): Boolean = keyStore().containsAlias(alias)

    override fun ensureKey(): String = ensureKey(System.currentTimeMillis())

    override fun certificate(): String? = runCatching { if (hasKey()) certificatePem() else null }.getOrNull()

    /** Creates the key pair when there is none. Returns the certificate as PEM. */
    fun ensureKey(now: Long): String {
        if (!hasKey()) generate(now)
        return certificatePem()
    }

    /** Removes the key pair. The next [ensureKey] makes a new one, which needs a new upload in the console. */
    override fun deleteKey() {
        if (hasKey()) keyStore().deleteEntry(alias)
    }

    /** The public certificate in PEM, never the private key. */
    fun certificatePem(): String = pem(keyStore().getCertificate(alias) ?: error("No key pair"))

    override fun sign(data: ByteArray): ByteArray {
        val key = keyStore().getKey(alias, null) as? java.security.PrivateKey ?: error("No key pair")
        return Signature.getInstance("SHA256withRSA").run {
            initSign(key)
            update(data)
            sign()
        }
    }

    private fun generate(now: Long) {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, ANDROID_KEYSTORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(X500Principal("CN=Ideas bank sync"))
                .setCertificateNotBefore(Date(now - ONE_DAY_MS))
                .setCertificateNotAfter(Date(now + TEN_YEARS_MS))
                .build(),
        )
        generator.generateKeyPair()
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    companion object {
        const val DEFAULT_ALIAS = "dev.pfongkye.ideas.bank"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ONE_DAY_MS = 24L * 60 * 60 * 1000
        private const val TEN_YEARS_MS = 3650L * ONE_DAY_MS

        /** PEM text of a certificate, 64 characters per line. */
        fun pem(certificate: Certificate): String {
            val body = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(certificate.encoded)
            return "-----BEGIN CERTIFICATE-----\n$body\n-----END CERTIFICATE-----\n"
        }
    }
}
