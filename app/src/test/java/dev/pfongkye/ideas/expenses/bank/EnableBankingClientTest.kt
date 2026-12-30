package dev.pfongkye.ideas.expenses.bank

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class EnableBankingClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: OkHttpEnableBankingClient

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        client = OkHttpEnableBankingClient(OkHttpClient(), "app-1", SoftwareSigner(), server.url("/").toString(), nowSeconds = { 1000 })
    }

    @After
    fun tearDown() = server.close()

    private fun reply(body: String, code: Int = 200) = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    private inline fun <reified E : BankException> failsWith(block: () -> Unit): E {
        try {
            block()
        } catch (e: BankException) {
            assertTrue("was $e", e is E)
            return e as E
        }
        fail("expected a failure")
        error("unreachable")
    }

    @Test
    fun aspspsAsksForTheCountryWithABearerToken() = runBlocking {
        reply("""{"aspsps":[{"name":"Caisse d'Epargne","country":"FR","maximum_consent_validity":15552000,"extra":1}]}""")
        val banks = client.aspsps("FR")
        assertEquals("Caisse d'Epargne", banks.single().name)
        assertEquals(15552000L, banks.single().maximumConsentValiditySeconds)
        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/aspsps?country=FR", req.target)
        val auth = req.headers["Authorization"]!!
        assertTrue(auth.startsWith("Bearer ") && auth.count { it == '.' } == 2)
    }

    @Test
    fun startAuthPostsTheDocumentedBody() = runBlocking {
        reply("""{"url":"https://bank.example/login","authorization_id":"x"}""")
        val url = client.startAuth(Aspsp("Caisse d'Epargne", "FR"), Instant.parse("2026-03-01T10:00:00Z"), "state-1", "https://localhost/callback")
        assertEquals("https://bank.example/login", url)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/auth", req.target)
        val body = jobj(req.body!!.utf8())
        assertEquals("2026-03-01T10:00:00.000000+00:00", body.obj("access").str("valid_until"))
        assertEquals("Caisse d'Epargne", body.obj("aspsp").str("name"))
        assertEquals("FR", body.obj("aspsp").str("country"))
        assertEquals("state-1", body.str("state"))
        assertEquals("https://localhost/callback", body.str("redirect_url"))
        assertEquals("personal", body.str("psu_type"))
    }

    @Test
    fun startAuthWithoutAUrlIsAnInvalidReply() = runBlocking {
        reply("""{}""")
        failsWith<BankException.InvalidReply> { runBlocking { client.startAuth(Aspsp("B", "FR"), Instant.EPOCH, "s", "r") } }
        Unit
    }

    @Test
    fun createSessionPostsTheCodeAndReadsTheAccounts() = runBlocking {
        reply(
            """{"session_id":"sess-1","accounts":[{"uid":"u1","cash_account_type":"CACC","currency":"EUR","account_id":{"iban":"FR7612345678901234567890123"}},
            |{"uid":"u2","cash_account_type":"CARD","currency":"EUR"}]}""".trimMargin(),
        )
        val session = client.createSession("the-code")
        assertEquals("sess-1", session.sessionId)
        assertEquals(listOf("u1", "u2"), session.accounts.map { it.uid })
        assertEquals("CARD", session.accounts[1].cashAccountType)
        val req = server.takeRequest()
        assertEquals("/sessions", req.target)
        assertEquals("the-code", jobj(req.body!!.utf8()).str("code"))
    }

    @Test
    fun transactionsFollowTheContinuationKeyUntilItIsAbsent() = runBlocking {
        val tx = """{"transaction_amount":{"amount":"1.00","currency":"EUR"},"credit_debit_indicator":"DBIT","status":"BOOK","booking_date":"2026-01-02"}"""
        reply("""{"transactions":[$tx,$tx],"continuation_key":"k1"}""")
        reply("""{"transactions":[$tx],"continuation_key":"k2"}""")
        reply("""{"transactions":[$tx]}""")
        val all = client.transactions("uid/1", LocalDate.of(2026, 1, 1))
        assertEquals(4, all.size)
        val first = server.takeRequest().url
        assertEquals("/accounts/uid%2F1/transactions", first.encodedPath)
        assertEquals("2026-01-01", first.queryParameter("date_from"))
        assertEquals(null, first.queryParameter("continuation_key"))
        assertEquals("k1", server.takeRequest().url.queryParameter("continuation_key"))
        assertEquals("k2", server.takeRequest().url.queryParameter("continuation_key"))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun deleteSessionSendsDeleteAndToleratesAnAlreadyGoneSession() = runBlocking {
        reply("", 204)
        client.deleteSession("sess-1")
        val req = server.takeRequest()
        assertEquals("DELETE", req.method)
        assertEquals("/sessions/sess-1", req.target)
        reply("""{"error":"NOT_FOUND"}""", 404)
        client.deleteSession("sess-1")
    }

    @Test
    fun unauthorizedMeansABadKeyOrApplicationId() {
        reply("""{"error":"WRONG_JWT"}""", 401)
        val e = failsWith<BankException.Unauthorized> { runBlocking { client.aspsps() } }
        assertEquals(401, e.code)
        assertFalse(e.retryable)
    }

    @Test
    fun forbiddenMeansABadKeyOrApplicationId() {
        reply("""{"error":"ACCESS_DENIED"}""", 403)
        failsWith<BankException.Unauthorized> { runBlocking { client.aspsps() } }
    }

    @Test
    fun tooManyRequestsIsRetryable() {
        reply("{}", 429)
        assertTrue(failsWith<BankException.RateLimited> { runBlocking { client.aspsps() } }.retryable)
    }

    @Test
    fun anExpiredSessionMeansTheConsentEnded() {
        reply("""{"message":"Session expired","error":"EXPIRED_SESSION"}""", 401)
        failsWith<BankException.ConsentExpired> { runBlocking { client.transactions("u", LocalDate.of(2026, 1, 1)) } }
    }

    @Test
    fun serverErrorsAreRetryableAndGarbageIsInvalid() {
        reply("oops", 503)
        assertTrue(failsWith<BankException.Http> { runBlocking { client.aspsps() } }.retryable)
        reply("not json")
        failsWith<BankException.InvalidReply> { runBlocking { client.aspsps() } }
    }

    @Test
    fun networkFailureIsATypedErrorWithoutTheUrl() {
        server.close()
        val e = failsWith<BankException.Network> { runBlocking { client.transactions("secret-uid-123", LocalDate.of(2026, 1, 1)) } }
        assertTrue(e.retryable)
        assertFalse(e.toString().contains("secret-uid-123"))
        assertNotNull(e.cause)
        assertFalse(e.cause!!.message.orEmpty().contains("secret-uid-123"))
    }

    @Test
    fun errorMessagesCarryNeitherTheBodyNorTheCode() {
        reply("""{"error":"WRONG_JWT","detail":"code=SECRETCODE iban FR7612345678901234567890123"}""", 401)
        val e = failsWith<BankException.Unauthorized> { runBlocking { client.createSession("SECRETCODE") } }
        assertFalse(e.message!!.contains("SECRETCODE") || e.message!!.contains("FR76"))
    }
}
