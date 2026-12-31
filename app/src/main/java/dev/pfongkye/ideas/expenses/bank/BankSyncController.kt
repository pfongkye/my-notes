package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.data.BankDao
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.Normalizer
import java.time.Clock

/** Why a bank call failed, in the words the screen maps to a message. Never carries a code, a token or a body. */
enum class BankFailure { NO_APPLICATION_ID, NO_KEY, UNAUTHORIZED, CONSENT_EXPIRED, RATE_LIMITED, NETWORK, SERVER, INVALID_REPLY }

fun BankException.failure(): BankFailure = when (this) {
    is BankException.Unauthorized -> BankFailure.UNAUTHORIZED
    is BankException.ConsentExpired -> BankFailure.CONSENT_EXPIRED
    is BankException.RateLimited -> BankFailure.RATE_LIMITED
    is BankException.Network -> BankFailure.NETWORK
    is BankException.Http -> BankFailure.SERVER
    is BankException.InvalidReply -> BankFailure.INVALID_REPLY
}

/** The one line the screen shows after an action. */
sealed interface BankMessage {
    data class Connected(val accounts: Int) : BankMessage

    /** The user refused at the bank, or the bank reported an error. */
    data object Denied : BankMessage

    /** The pasted address was not the callback of this login. */
    data object InvalidAddress : BankMessage

    data class Synced(val created: Int, val updated: Int, val accounts: Int, val skippedCardTotals: Int) : BankMessage

    data object Disconnected : BankMessage

    data class Failed(val reason: BankFailure) : BankMessage
}

enum class ConsentStatus { NONE, ACTIVE, EXPIRING_SOON, EXPIRED }

/** What the "Bank sync" screen shows. Holds no session id, no code and no full IBAN. */
data class BankSyncUiState(
    val applicationId: String = "",
    val hasKey: Boolean = false,
    /** The certificate to upload to Enable Banking: public, so fine to show and share. Null until the key exists. */
    val certificate: String? = null,
    val connected: Boolean = false,
    val bankName: String? = null,
    val accounts: List<StoredAccount> = emptyList(),
    val consent: ConsentStatus = ConsentStatus.NONE,
    val consentExpiresAtMillis: Long? = null,
    /** The banks of the country, loaded on request. Null before. */
    val banks: List<Aspsp>? = null,
    val busy: Boolean = false,
    /** The login page to show now (WebView or browser). Cleared when the user leaves it. */
    val loginUrl: String? = null,
    /** A login was started and has not come back: the paste field is useful. */
    val awaitingRedirect: Boolean = false,
    val periodic: Boolean = false,
    val perDay: Int = 1,
    val lastSyncAt: Long? = null,
    val message: BankMessage? = null,
)

/**
 * The logic of the "Bank sync" screen, free of Android so it is tested with a fake client. The client depends on the
 * application id (it is the `kid` of every token), so [clientFactory] makes a new one for each action.
 */
class BankSyncController(
    private val store: BankConnectionStore,
    private val keys: BankKeys,
    private val settings: BankSyncSettings,
    private val schedule: BankSyncSchedule,
    private val dao: BankDao,
    private val clock: Clock = Clock.systemDefaultZone(),
    /** Runs after a manual sync imported its movements, see [BankSyncService]. */
    private val afterSync: suspend () -> Unit = {},
    private val clientFactory: (applicationId: String) -> EnableBankingClient,
) {
    private val mutable = MutableStateFlow(BankSyncUiState())
    val state: StateFlow<BankSyncUiState> = mutable.asStateFlow()

    private fun client() = clientFactory(store.load().applicationId)

    private fun connector() = BankConnector(client(), store, clock)

    /** Reads the stored state again. Call it when the screen opens and after every change. */
    fun refresh() {
        val c = store.load()
        val now = clock.millis()
        val hasKey = runCatching { keys.hasKey() }.getOrDefault(false)
        mutable.update {
            it.copy(
                applicationId = c.applicationId,
                hasKey = hasKey,
                certificate = if (hasKey) keys.certificate() else null,
                connected = c.connected,
                bankName = c.aspspName,
                accounts = c.accounts,
                consent = consentStatus(c, now),
                consentExpiresAtMillis = c.consentExpiresAtMillis,
                awaitingRedirect = c.pendingAuth != null,
                periodic = settings.periodic,
                perDay = settings.perDay,
                lastSyncAt = settings.lastSyncAt,
            )
        }
    }

    fun consentStatus(c: BankConnection, now: Long): ConsentStatus {
        val end = c.consentExpiresAtMillis
        return when {
            !c.connected -> ConsentStatus.NONE
            end == null -> ConsentStatus.ACTIVE
            end <= now -> ConsentStatus.EXPIRED
            end - now < BankSyncPolicy.RECONNECT_WARNING_DAYS * DAY_MS -> ConsentStatus.EXPIRING_SOON
            else -> ConsentStatus.ACTIVE
        }
    }

    fun setApplicationId(id: String) {
        connector().setApplicationId(id)
        // The session of the old id is gone with it, so the periodic work has nothing left to do.
        if (!store.load().connected) {
            settings.periodic = false
            schedule.cancel()
        }
        refresh()
    }

    /** Makes the key pair when there is none and shows its certificate. */
    fun generateKey() {
        try {
            keys.ensureKey()
        } catch (_: Exception) {
            return fail(BankFailure.NO_KEY)
        }
        refresh()
    }

    /** Loads the banks to choose from. Needs the application id and the uploaded certificate. */
    suspend fun loadBanks() = action {
        precondition()?.let { return@action fail(it) }
        val banks = client().aspsps().sortedBy { it.name.lowercase() }
        mutable.update { it.copy(banks = banks) }
    }

    /** Starts the login at [bank]. The page to open is in [BankSyncUiState.loginUrl] afterwards. */
    suspend fun connect(bank: Aspsp) = action {
        precondition()?.let { return@action fail(it) }
        val url = connector().begin(bank)
        mutable.update { it.copy(loginUrl = url) }
    }

    /**
     * Starts a new login at the bank of the current connection (the consent is ending or ended). The bank is found again
     * by name in the list, since the stored connection keeps only the name.
     */
    suspend fun reconnect() = action {
        precondition()?.let { return@action fail(it) }
        val name = store.load().aspspName ?: return@action fail(BankFailure.CONSENT_EXPIRED)
        val bank = client().aspsps().firstOrNull { it.name == name } ?: return@action fail(BankFailure.INVALID_REPLY)
        val url = connector().begin(bank)
        mutable.update { it.copy(loginUrl = url) }
    }

    /** The login page was closed or handed to the browser. The login stays open for the paste field. */
    fun loginPageClosed() = mutable.update { it.copy(loginUrl = null) }

    /** Gives up the login that was started. Forgets its state so an old address is refused. */
    fun cancelLogin() {
        store.save(store.load().copy(pendingAuth = null))
        mutable.update { it.copy(loginUrl = null) }
        refresh()
    }

    /** The WebView reached the callback, or the user pasted [input] (an address or just the code). */
    suspend fun finishLogin(input: String) = action {
        val pending = store.load().pendingAuth?.state
        val address = BankRedirect.fromPaste(input, pending)
        mutable.update { it.copy(loginUrl = null) }
        val message = when (val result = connector().finish(address)) {
            is ConnectResult.Connected -> BankMessage.Connected(result.accounts.size)
            is ConnectResult.Denied -> BankMessage.Denied
            ConnectResult.Invalid -> BankMessage.InvalidAddress
        }
        mutable.update { it.copy(message = message) }
        refresh()
    }

    /** Reads the accounts now and fills the drafts list. Never creates an expense. */
    suspend fun syncNow() = action {
        val result = BankSyncService(client(), store, dao, clock, afterSync = afterSync).sync()
        settings.lastSyncAt = clock.millis()
        mutable.update { it.copy(message = BankMessage.Synced(result.counts.created, result.counts.updated, result.accounts, result.skippedCardTotals)) }
    }

    /**
     * Ends the session at the bank when it can and forgets everything stored here, then stops the periodic work.
     * [deleteKey] also removes the key pair (used when all the module data is deleted): the next connection then needs
     * a new certificate upload.
     */
    suspend fun disconnect(deleteKey: Boolean = false) {
        mutable.update { it.copy(busy = true) }
        try {
            connector().disconnect()
        } finally {
            schedule.cancel()
            settings.reset()
            if (deleteKey) {
                try {
                    keys.deleteKey()
                } catch (_: Exception) {
                    // The key is gone or the Keystore is unavailable: nothing more to remove.
                }
            }
            mutable.update { it.copy(busy = false, banks = null, loginUrl = null, message = if (deleteKey) null else BankMessage.Disconnected) }
            refresh()
        }
    }

    /** Switches the periodic sync. Without a live connection it stays off. */
    fun setPeriodic(on: Boolean) {
        val enable = on && store.load().connected
        settings.periodic = enable
        if (enable) schedule.schedule(settings.perDay) else schedule.cancel()
        refresh()
    }

    fun setPerDay(perDay: Int) {
        settings.perDay = BankSyncPolicy.clampPerDay(perDay)
        if (settings.periodic) schedule.schedule(settings.perDay)
        refresh()
    }

    fun dismissMessage() = mutable.update { it.copy(message = null) }

    private fun precondition(): BankFailure? = when {
        store.load().applicationId.isEmpty() -> BankFailure.NO_APPLICATION_ID
        !runCatching { keys.hasKey() }.getOrDefault(false) -> BankFailure.NO_KEY
        else -> null
    }

    private fun fail(reason: BankFailure) = mutable.update { it.copy(message = BankMessage.Failed(reason)) }

    private suspend fun action(block: suspend () -> Unit) {
        mutable.update { it.copy(busy = true, message = null) }
        try {
            block()
        } catch (e: BankException) {
            fail(e.failure())
        } finally {
            mutable.update { it.copy(busy = false) }
            refresh()
        }
    }

    companion object {
        private const val DAY_MS = 24L * 60 * 60 * 1000

        /** The name to prefill the picker with: the bank Enable Banking lists as Caisse d'Epargne. */
        const val DEFAULT_BANK_QUERY = "Caisse d Epargne"

        /** Lower case, accents and punctuation removed, so "Caisse d'Épargne" and "caisse d epargne" are the same. */
        fun fold(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
                .replace(Regex("[^a-z0-9]+"), " ").trim()

        /** The banks whose name contains every word of [query], accents and case ignored. All of them for a blank query. */
        fun filter(banks: List<Aspsp>, query: String): List<Aspsp> {
            val words = fold(query).split(' ').filter { it.isNotEmpty() }
            return banks.filter { bank -> fold(bank.name).let { name -> words.all { it in name } } }
        }
    }
}
