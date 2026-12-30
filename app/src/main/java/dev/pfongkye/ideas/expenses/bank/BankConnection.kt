package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.ai.SecretStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/** An account of the current session. The IBAN is kept masked: only the last four characters. */
@Serializable
data class StoredAccount(
    /** Only valid with this session. Used to read transactions, never as a long term key. */
    val uid: String,
    /** Short hash of the IBAN, stable across consents. The key used in the database. */
    val ref: String,
    /** `CACC` for a current account, `CARD` for a card account, as the bank says. */
    val type: String? = null,
    val currency: String? = null,
    val maskedIban: String = "",
) {
    val isCard: Boolean get() = type.equals("CARD", ignoreCase = true)
}

/** The login that was started and has not come back yet. */
@Serializable
data class PendingAuth(
    val state: String,
    val aspspName: String,
    val validUntilMillis: Long,
)

/**
 * Everything the bank link needs. It holds the session id, which is a credential, so it is stored only through
 * [SecretStore] (Keystore encrypted, outside backups), never in Room.
 */
@Serializable
data class BankConnection(
    val applicationId: String = "",
    val aspspName: String? = null,
    val sessionId: String? = null,
    val accounts: List<StoredAccount> = emptyList(),
    /** When the consent ends, epoch millis. */
    val consentExpiresAtMillis: Long? = null,
    val pendingAuth: PendingAuth? = null,
    /** Epoch day of the last successful sync of each account [StoredAccount.ref]. */
    val lastSyncDay: Map<String, Long> = emptyMap(),
) {
    val connected: Boolean get() = !sessionId.isNullOrEmpty()

    fun consentActive(nowMillis: Long): Boolean = connected && (consentExpiresAtMillis == null || consentExpiresAtMillis > nowMillis)
}

interface BankConnectionStore {
    fun load(): BankConnection

    fun save(connection: BankConnection)

    /** Forgets everything: application id, session, accounts, pending login. */
    fun clear()
}

/** Keeps the connection as one encrypted value in the [SecretStore]. A value that cannot be read counts as no connection. */
class SecretBankConnectionStore(private val secrets: SecretStore) : BankConnectionStore {
    private val json = Json { ignoreUnknownKeys = true }

    override fun load(): BankConnection =
        secrets.getNamed(NAME)?.let { runCatching { json.decodeFromString<BankConnection>(it) }.getOrNull() } ?: BankConnection()

    override fun save(connection: BankConnection) = secrets.setNamed(NAME, json.encodeToString(BankConnection.serializer(), connection))

    override fun clear() = secrets.clearNamed(NAME)

    companion object {
        /** The name in the secret store. The `named_` file key is already refused by the backup tests. */
        const val NAME = "bank_connection"
    }
}

/** For tests. */
class InMemoryBankConnectionStore(private var value: BankConnection = BankConnection()) : BankConnectionStore {
    override fun load() = value

    override fun save(connection: BankConnection) {
        value = connection
    }

    override fun clear() {
        value = BankConnection()
    }
}

/** The key of an account in the database. */
object AccountRef {
    /**
     * 12 hex characters of SHA-256 over the IBAN without spaces. Not reversible in practice from the stored part (48 bits
     * of a hash), but not secret either: it only has to keep accounts apart and stay the same when a consent is renewed.
     * An account with no IBAN falls back to its uid, which means a renewed consent imports its history once more.
     */
    fun of(account: BankAccount): String {
        val iban = account.accountId?.iban?.filter { it.isLetterOrDigit() }?.uppercase()
        val source = if (iban.isNullOrEmpty()) "uid:${account.uid}" else "iban:$iban"
        return MessageDigest.getInstance("SHA-256").digest("ideas-bank:$source".toByteArray())
            .joinToString("") { "%02x".format(it) }.take(12)
    }

    fun stored(account: BankAccount) = StoredAccount(
        uid = account.uid,
        ref = of(account),
        type = account.cashAccountType,
        currency = account.currency,
        maskedIban = IbanMask.mask(account.accountId?.iban),
    )
}
