package dev.pfongkye.ideas.expenses.bank

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** A bank the API can connect to. [maximumConsentValiditySeconds] is how long the bank lets a consent last. */
@Serializable
data class Aspsp(
    val name: String,
    val country: String = "",
    @SerialName("maximum_consent_validity") val maximumConsentValiditySeconds: Long? = null,
)

@Serializable
internal data class AspspsReply(val aspsps: List<Aspsp> = emptyList())

@Serializable
internal data class AuthReply(val url: String? = null)

@Serializable
data class BankAccountId(val iban: String? = null)

/** One account of a session. [uid] is only valid with that session, so it is never used as a long term key. */
@Serializable
data class BankAccount(
    val uid: String,
    @SerialName("account_id") val accountId: BankAccountId? = null,
    @SerialName("cash_account_type") val cashAccountType: String? = null,
    val currency: String? = null,
    val name: String? = null,
)

@Serializable
data class BankSession(
    @SerialName("session_id") val sessionId: String,
    val accounts: List<BankAccount> = emptyList(),
)

@Serializable
data class BankAmount(val amount: String, val currency: String)

@Serializable
data class BankParty(val name: String? = null)

/** A transaction as the API returns it. Only the fields the importer reads. */
@Serializable
data class BankTransactionDto(
    @SerialName("entry_reference") val entryReference: String? = null,
    @SerialName("transaction_id") val transactionId: String? = null,
    @SerialName("transaction_amount") val transactionAmount: BankAmount,
    @SerialName("credit_debit_indicator") val creditDebitIndicator: String? = null,
    val status: String? = null,
    @SerialName("booking_date") val bookingDate: String? = null,
    @SerialName("value_date") val valueDate: String? = null,
    @SerialName("transaction_date") val transactionDate: String? = null,
    val creditor: BankParty? = null,
    val debtor: BankParty? = null,
    @SerialName("remittance_information") val remittanceInformation: List<String> = emptyList(),
)

@Serializable
internal data class TransactionsReply(
    val transactions: List<BankTransactionDto> = emptyList(),
    @SerialName("continuation_key") val continuationKey: String? = null,
)

/** Why a call failed. Messages never carry codes, tokens, session ids, IBANs or response bodies. */
sealed class BankException(message: String, val retryable: Boolean, cause: Throwable? = null) : Exception(message, cause) {
    /** 401 or 403: the application id or the key is wrong, or the key was not uploaded. */
    class Unauthorized(val code: Int) : BankException("The bank service refused the application key or id ($code)", retryable = false)

    /** The consent ended or was revoked: the user has to connect again. */
    class ConsentExpired : BankException("The bank consent has expired", retryable = false)

    class RateLimited : BankException("Too many requests, try again later", retryable = true)

    class Network(cause: Throwable) : BankException("Network error", retryable = true, cause = cause)

    class Http(val code: Int) : BankException("The bank service answered with an error ($code)", retryable = code >= 500)

    class InvalidReply : BankException("Unreadable reply from the bank service", retryable = false)
}

/** How long a consent should ask for. */
object ConsentValidity {
    private val margin = Duration.ofMinutes(10)
    private val cap = Duration.ofDays(180)
    private val fallback = Duration.ofDays(90)
    private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSxxx").withZone(ZoneOffset.UTC)

    /**
     * The bank's maximum minus 10 minutes (the bank refuses a request that is exactly at its limit when clocks differ),
     * capped at 180 days. 90 days when the bank does not say.
     */
    fun duration(maximumSeconds: Long?): Duration {
        if (maximumSeconds == null || maximumSeconds <= 0) return fallback
        val wanted = Duration.ofSeconds(maximumSeconds).minus(margin)
        return minOf(maxOf(wanted, Duration.ofMinutes(1)), cap)
    }

    fun validUntil(now: Instant, maximumSeconds: Long?): Instant = now.plus(duration(maximumSeconds))

    fun format(instant: Instant): String = format.format(instant)
}

/** Masks an IBAN to its last four characters, the only part shown or kept in text. */
object IbanMask {
    fun mask(iban: String?): String {
        val clean = iban.orEmpty().filter { it.isLetterOrDigit() }
        return if (clean.length < 4) "****" else "**** " + clean.takeLast(4)
    }
}
