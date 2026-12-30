package dev.pfongkye.ideas.expenses.bank

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/** A software RSA key standing in for the AndroidKeyStore key, which Robolectric cannot provide. */
class SoftwareSigner : JwtSigner {
    val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

    override fun sign(data: ByteArray): ByteArray = Signature.getInstance("SHA256withRSA").run {
        initSign(keyPair.private)
        update(data)
        sign()
    }
}

class EnableBankingJwtTest {
    private val signer = SoftwareSigner()
    private val decoder = Base64.getUrlDecoder()

    @Test
    fun headerAndClaimsFollowTheApiContract() {
        val jwt = EnableBankingJwt.build("app-id-1", signer, nowSeconds = 1_700_000_000)
        val parts = jwt.split('.')
        assertEquals(3, parts.size)
        assertTrue("no padding", parts.none { it.contains('=') })
        val header = jobj(String(decoder.decode(parts[0])))
        assertEquals("JWT", header.str("typ"))
        assertEquals("RS256", header.str("alg"))
        assertEquals("app-id-1", header.str("kid"))
        val claims = jobj(String(decoder.decode(parts[1])))
        assertEquals("enablebanking.com", claims.str("iss"))
        assertEquals("api.enablebanking.com", claims.str("aud"))
        assertEquals(1_700_000_000L, claims.lng("iat"))
        assertTrue(claims.lng("exp") - claims.lng("iat") <= 3600)
        assertTrue(claims.lng("exp") > claims.lng("iat"))
    }

    @Test
    fun signatureVerifiesWithThePublicKey() {
        val jwt = EnableBankingJwt.build("app", signer, 1000)
        val (h, c, s) = jwt.split('.')
        val ok = Signature.getInstance("SHA256withRSA").run {
            initVerify(signer.keyPair.public)
            update("$h.$c".toByteArray(Charsets.US_ASCII))
            verify(decoder.decode(s))
        }
        assertTrue(ok)
        val tampered = Signature.getInstance("SHA256withRSA").run {
            initVerify(signer.keyPair.public)
            update("$h.${c}x".toByteArray(Charsets.US_ASCII))
            runCatching { verify(decoder.decode(s)) }.getOrDefault(false)
        }
        assertEquals(false, tampered)
    }

    @Test
    fun applicationIdIsEscapedInTheHeader() {
        val jwt = EnableBankingJwt.build("a\"b", signer, 1)
        assertEquals("a\"b", jobj(String(decoder.decode(jwt.split('.')[0]))).str("kid"))
    }

    @Test
    fun aLifetimeOverOneHourIsRefused() {
        try {
            EnableBankingJwt.build("app", signer, 1, ttlSeconds = 3601)
            fail("expected refusal")
        } catch (_: IllegalArgumentException) {
        }
    }
}
