package dev.pfongkye.ideas.expenses.bank

import org.junit.Assert.assertEquals
import org.junit.Test

/** The paste fallback: what the user copies from the browser goes through [BankRedirect.fromPaste] then [BankRedirect.parse]. */
class BankPasteTest {
    private fun read(input: String, state: String? = "s1") = BankRedirect.parse(BankRedirect.fromPaste(input, state), state)

    @Test
    fun aFullAddressIsReadAsIs() {
        assertEquals(BankRedirectResult.Code("abc"), read("https://localhost/callback?code=abc&state=s1"))
        assertEquals(BankRedirectResult.Code("abc"), read("  \"https://localhost/callback?code=abc&state=s1\"\n"))
    }

    @Test
    fun aWrongOrMissingStateInAnAddressIsRejected() {
        assertEquals(BankRedirectResult.StateMismatch, read("https://localhost/callback?code=abc&state=other"))
        assertEquals(BankRedirectResult.StateMismatch, read("https://localhost/callback?code=abc"))
        assertEquals(BankRedirectResult.StateMismatch, read("https://localhost/callback?code=abc&state=s1", state = null))
    }

    @Test
    fun aBareCodeUsesTheStoredState() {
        assertEquals(BankRedirectResult.Code("3f2b-9c"), read(" 3f2b-9c "))
        // A code with characters that need escaping survives the round trip.
        assertEquals(BankRedirectResult.Code("ab+c%2Fd"), read("ab+c%2Fd"))
    }

    @Test
    fun withoutALoginInProgressNothingIsAccepted() {
        assertEquals(BankRedirectResult.NotACallback, read("abc", state = null))
    }

    @Test
    fun otherTextIsNotACallback() {
        assertEquals(BankRedirectResult.NotACallback, read("hello world"))
        assertEquals(BankRedirectResult.NotACallback, read("https://example.com/callback?code=abc&state=s1"))
        assertEquals(BankRedirectResult.NotACallback, read(""))
        assertEquals(BankRedirectResult.NotACallback, read("localhost/callback?code=abc&state=s1"))
    }

    @Test
    fun anErrorAddressIsReportedAfterTheStateCheck() {
        assertEquals(BankRedirectResult.Denied("access_denied"), read("https://localhost/callback?error=access_denied&state=s1"))
        assertEquals(BankRedirectResult.StateMismatch, read("https://localhost/callback?error=access_denied&state=x"))
    }
}
