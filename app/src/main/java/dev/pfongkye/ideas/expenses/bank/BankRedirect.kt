package dev.pfongkye.ideas.expenses.bank

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.security.MessageDigest
import java.security.SecureRandom

/** What the address the bank sent the user back to says. */
sealed interface BankRedirectResult {
    /** A valid return: the [code] to trade for a session. */
    data class Code(val code: String) : BankRedirectResult

    /** The user refused or the bank reported an error. [reason] is the bank's short `error` value, never a code. */
    data class Denied(val reason: String) : BankRedirectResult

    /** A callback address whose `state` is not the one this app made. Never trade its code. */
    data object StateMismatch : BankRedirectResult

    /** Not the callback address, or it has no code. Nothing was consumed. */
    data object NotACallback : BankRedirectResult
}

/**
 * The callback address (`https://localhost/callback?code=...&state=...`). The app is registered with this redirect, which
 * leads nowhere on a phone, so the WebView stops the navigation when it reaches it, and the user can instead paste the
 * address they see. Both go through [parse].
 */
object BankRedirect {
    const val REDIRECT_URL = "https://localhost/callback"

    /** True when [url] is the callback address, whatever its query. Used to intercept the WebView navigation. */
    fun isCallback(url: String): Boolean = callback(url) != null

    /** A fresh random `state`, 128 bits of hex. */
    fun newState(random: SecureRandom = SecureRandom()): String =
        ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /** Reads [input] (an address, possibly pasted with spaces) against the [expectedState] stored for this login. */
    fun parse(input: String, expectedState: String?): BankRedirectResult {
        val url = callback(input) ?: return BankRedirectResult.NotACallback
        val state = url.queryParameter("state")
        if (expectedState.isNullOrEmpty() || state == null ||
            !MessageDigest.isEqual(state.toByteArray(), expectedState.toByteArray())
        ) {
            return BankRedirectResult.StateMismatch
        }
        url.queryParameter("error")?.let { return BankRedirectResult.Denied(it.take(40).filter { c -> c.isLetterOrDigit() || c == '_' }) }
        val code = url.queryParameter("code")?.takeIf { it.isNotBlank() } ?: return BankRedirectResult.NotACallback
        return BankRedirectResult.Code(code)
    }

    /**
     * What the user pasted, as an address [parse] can read. A full address passes through. A bare code (no scheme, no
     * path, no query) is put into the callback address together with [expectedState], because the bank page of the
     * browser shows the whole address and the user may copy only the part after `code=`. In that case the state cannot
     * be checked against anything, but it is still single use and the user pasted it on purpose.
     */
    fun fromPaste(input: String, expectedState: String?): String {
        val text = input.trim().trim('"', '\'', '<', '>')
        if (text.isEmpty() || expectedState.isNullOrEmpty() || text.any { it.isWhitespace() || it in "/?&=:#" }) return text
        return okhttp3.HttpUrl.Builder().scheme("https").host("localhost").addPathSegment("callback")
            .addQueryParameter("code", text).addQueryParameter("state", expectedState).build().toString()
    }

    private fun callback(input: String): okhttp3.HttpUrl? {
        val url = input.trim().toHttpUrlOrNull() ?: return null
        return url.takeIf { it.scheme == "https" && it.host == "localhost" && it.encodedPath == "/callback" }
    }
}
