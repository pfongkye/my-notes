package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.ai.InMemorySecretStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class BankBasicsTest {
    private val now = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun consentIsTheBankMaximumMinusTenMinutes() {
        assertEquals(Duration.ofDays(30).minusMinutes(10), ConsentValidity.duration(Duration.ofDays(30).seconds))
        assertEquals(now.plus(Duration.ofDays(30).minusMinutes(10)), ConsentValidity.validUntil(now, Duration.ofDays(30).seconds))
    }

    @Test
    fun consentIsCappedAt180DaysAndFallsBackTo90() {
        assertEquals(Duration.ofDays(180), ConsentValidity.duration(Duration.ofDays(365).seconds))
        assertEquals(Duration.ofDays(90), ConsentValidity.duration(null))
        assertEquals(Duration.ofDays(90), ConsentValidity.duration(0))
        assertTrue(ConsentValidity.duration(5) > Duration.ZERO)
    }

    @Test
    fun ibanIsMaskedToItsLastFour() {
        assertEquals("**** 0123", IbanMask.mask("FR76 1234 5678 9012 3456 7890 123"))
        assertEquals("****", IbanMask.mask(null))
        assertEquals("****", IbanMask.mask("FR"))
        assertFalse(IbanMask.mask("FR7612345678901234567890123").contains("7612"))
    }

    @Test
    fun accountRefIsStableForAnIbanAndHidesIt() {
        val a = BankAccount("uid-1", BankAccountId("FR76 1234 5678 9012 3456 7890 123"))
        val b = BankAccount("uid-2", BankAccountId("fr7612345678901234567890123"))
        assertEquals(AccountRef.of(a), AccountRef.of(b))
        assertEquals(12, AccountRef.of(a).length)
        assertFalse(AccountRef.of(a).contains("7612"))
        assertNotEquals(AccountRef.of(a), AccountRef.of(BankAccount("uid-3", BankAccountId("FR0000000000000000000000000"))))
        val stored = AccountRef.stored(a)
        assertEquals("**** 0123", stored.maskedIban)
    }

    @Test
    fun redirectParsesTheCodeWhenTheStateMatches() {
        val ok = BankRedirect.parse("  https://localhost/callback?code=abc&state=s1 \n", "s1")
        assertEquals(BankRedirectResult.Code("abc"), ok)
        assertEquals(BankRedirectResult.StateMismatch, BankRedirect.parse("https://localhost/callback?code=abc&state=other", "s1"))
        assertEquals(BankRedirectResult.StateMismatch, BankRedirect.parse("https://localhost/callback?code=abc", "s1"))
        assertEquals(BankRedirectResult.StateMismatch, BankRedirect.parse("https://localhost/callback?code=abc&state=s1", null))
    }

    @Test
    fun redirectReportsAnErrorAndIgnoresOtherAddresses() {
        assertEquals(BankRedirectResult.Denied("access_denied"), BankRedirect.parse("https://localhost/callback?error=access_denied&state=s1", "s1"))
        assertEquals(BankRedirectResult.NotACallback, BankRedirect.parse("https://evil.example/callback?code=abc&state=s1", "s1"))
        assertEquals(BankRedirectResult.NotACallback, BankRedirect.parse("http://localhost/callback?code=abc&state=s1", "s1"))
        assertEquals(BankRedirectResult.NotACallback, BankRedirect.parse("hello", "s1"))
        assertEquals(BankRedirectResult.NotACallback, BankRedirect.parse("https://localhost/callback?state=s1", "s1"))
        assertTrue(BankRedirect.isCallback("https://localhost/callback?x=1"))
        assertFalse(BankRedirect.isCallback("https://localhost/other"))
        assertNotEquals(BankRedirect.newState(), BankRedirect.newState())
    }

    @Test
    fun theConnectionLivesInTheSecretStoreAndClearsCompletely() {
        val secrets = InMemorySecretStore()
        val store = SecretBankConnectionStore(secrets)
        assertFalse(store.load().connected)
        store.save(BankConnection(applicationId = "app", sessionId = "SESSION-SECRET", accounts = listOf(StoredAccount("u", "r", "CACC", "EUR", "**** 1234"))))
        assertEquals("SESSION-SECRET", SecretBankConnectionStore(secrets).load().sessionId)
        assertTrue(secrets.getNamed(SecretBankConnectionStore.NAME)!!.contains("**** 1234"))
        store.clear()
        assertEquals(BankConnection(), store.load())
        assertEquals(null, secrets.getNamed(SecretBankConnectionStore.NAME))
    }

    @Test
    fun anUnreadableStoredValueCountsAsNoConnection() {
        val secrets = InMemorySecretStore()
        secrets.setNamed(SecretBankConnectionStore.NAME, "{broken")
        assertFalse(SecretBankConnectionStore(secrets).load().connected)
    }
}
