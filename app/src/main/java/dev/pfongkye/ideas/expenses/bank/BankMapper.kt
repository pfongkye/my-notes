package dev.pfongkye.ideas.expenses.bank

import dev.pfongkye.ideas.expenses.Money
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** A bank transaction in the app's terms. Only debits are mapped, see [BankMapper.map]. */
data class BankTx(
    /** The bank's own id: `transaction_id`, else `entry_reference`. Null when neither is given. */
    val extKey: String?,
    val amountMinor: Long,
    val currency: String,
    val dateDay: Long,
    val label: String,
    val booked: Boolean,
    /** The raw text the bank gave, used for the comparisons and the deferred-debit check. */
    val rawLabel: String,
) {
    val status: String get() = if (booked) "BOOK" else "PDNG"

    /** The content key: what two reads of the same movement share when the bank gives no id. */
    fun fingerprint(): String = "$amountMinor|$currency|$dateDay|${BankLabel.key(rawLabel)}"
}

object BankMapper {
    /**
     * Maps an API transaction. Credits and refunds (`CRDT`) give null: the module records spending, and a refund is not
     * a negative expense here (documented limit). A transaction with no readable amount or date gives null too.
     */
    fun map(dto: BankTransactionDto): BankTx? {
        if (!dto.creditDebitIndicator.equals("DBIT", ignoreCase = true)) return null
        val currency = dto.transactionAmount.currency.uppercase()
        val minor = amountMinor(dto.transactionAmount.amount, currency) ?: return null
        if (minor <= 0) return null
        val day = listOf(dto.transactionDate, dto.bookingDate, dto.valueDate).firstNotNullOfOrNull { date(it) } ?: return null
        val raw = rawLabel(dto)
        val clean = BankLabel.clean(raw).ifBlank { raw }.take(MAX_LABEL)
        return BankTx(
            extKey = (dto.transactionId?.takeIf { it.isNotBlank() } ?: dto.entryReference?.takeIf { it.isNotBlank() }),
            amountMinor = minor,
            currency = currency,
            dateDay = day.toEpochDay(),
            label = clean.ifBlank { "Bank" },
            booked = dto.status.equals("BOOK", ignoreCase = true),
            rawLabel = raw,
        )
    }

    /** The merchant (creditor) when the bank names one, else the remittance lines. */
    fun rawLabel(dto: BankTransactionDto): String {
        val remittance = dto.remittanceInformation.joinToString(" ").trim()
        val name = dto.creditor?.name?.trim().orEmpty()
        return when {
            name.isNotEmpty() && remittance.isNotEmpty() && !remittance.contains(name, ignoreCase = true) -> "$name $remittance"
            name.isNotEmpty() -> name
            else -> remittance
        }
    }

    /** "12.34" to 1234, using the minor digits of [currency]. Null when it is not a number. */
    fun amountMinor(amount: String, currency: String): Long? = try {
        BigDecimal(amount.trim()).abs().movePointRight(Money.digitsOf(currency)).setScale(0, RoundingMode.HALF_UP).longValueExact()
    } catch (_: Exception) {
        null
    }

    private fun date(text: String?): LocalDate? = try {
        text?.takeIf { it.isNotBlank() }?.let { LocalDate.parse(it.take(10)) }
    } catch (_: DateTimeParseException) {
        null
    }

    private const val MAX_LABEL = 80
}
