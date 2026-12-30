package dev.pfongkye.ideas.expenses.bank

import java.time.Clock
import java.time.Instant

/** How finishing a login ended. */
sealed interface ConnectResult {
    data class Connected(val accounts: List<StoredAccount>) : ConnectResult

    data class Denied(val reason: String) : ConnectResult

    /** The address was not the callback, or came from another login. Try again. */
    data object Invalid : ConnectResult
}

/**
 * The connect and disconnect flow. [begin] stores the `state` it made, [finish] takes the address the bank sent the user
 * back to. A stored state is used once: after a callback it is gone, whether it worked or not.
 */
class BankConnector(
    private val client: EnableBankingClient,
    private val store: BankConnectionStore,
    private val clock: Clock = Clock.systemUTC(),
    private val newState: () -> String = { BankRedirect.newState() },
) {
    /** Saves the application id the user typed. Changing it drops any session, which belongs to the old id. */
    fun setApplicationId(id: String) {
        val current = store.load()
        val clean = id.trim()
        if (clean == current.applicationId) return
        store.save(BankConnection(applicationId = clean))
    }

    /** The banks of [country], to choose from. */
    suspend fun banks(country: String = "FR"): List<Aspsp> = client.aspsps(country)

    /** Starts a login and returns the page to open. The consent asks for the bank's maximum, see [ConsentValidity]. */
    suspend fun begin(aspsp: Aspsp): String {
        val state = newState()
        val validUntil = ConsentValidity.validUntil(Instant.now(clock), aspsp.maximumConsentValiditySeconds)
        val url = client.startAuth(aspsp, validUntil, state, BankRedirect.REDIRECT_URL)
        store.save(store.load().copy(pendingAuth = PendingAuth(state, aspsp.name, validUntil.toEpochMilli())))
        return url
    }

    suspend fun finish(redirect: String): ConnectResult {
        val connection = store.load()
        val pending = connection.pendingAuth ?: return ConnectResult.Invalid
        val result = BankRedirect.parse(redirect, pending.state)
        if (result == BankRedirectResult.NotACallback) return ConnectResult.Invalid
        // A callback answers this login once, so the state goes now.
        store.save(connection.copy(pendingAuth = null))
        return when (result) {
            is BankRedirectResult.Code -> {
                val session = client.createSession(result.code)
                store.save(
                    store.load().copy(
                        aspspName = pending.aspspName,
                        sessionId = session.sessionId,
                        accounts = session.accounts.map(AccountRef::stored),
                        consentExpiresAtMillis = pending.validUntilMillis,
                        pendingAuth = null,
                    ),
                )
                ConnectResult.Connected(store.load().accounts)
            }
            is BankRedirectResult.Denied -> ConnectResult.Denied(result.reason)
            else -> ConnectResult.Invalid
        }
    }

    /** Ends the session at the bank when it can, and always forgets everything stored here. */
    suspend fun disconnect() {
        val session = store.load().sessionId
        try {
            if (!session.isNullOrEmpty()) client.deleteSession(session)
        } catch (_: BankException) {
            // The consent then ends by itself. Local data goes anyway.
        } finally {
            store.clear()
        }
    }
}
