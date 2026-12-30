package dev.pfongkye.ideas.expenses.bank

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate

class FakeEnableBankingClient : EnableBankingClient {
    var banks = listOf(Aspsp("Caisse d'Epargne", "FR", 15552000))
    var session = BankSession("sess-1", listOf(BankAccount("uid-1", BankAccountId("FR7612345678901234567890123"), "CACC", "EUR")))
    val transactionsByUid = mutableMapOf<String, List<BankTransactionDto>>()
    val dateFromByUid = mutableMapOf<String, LocalDate>()
    var failDelete = false
    val deleted = mutableListOf<String>()
    var lastValidUntil: Instant? = null
    var lastState: String? = null
    var lastCode: String? = null

    override suspend fun aspsps(country: String) = banks

    override suspend fun startAuth(aspsp: Aspsp, validUntil: Instant, state: String, redirectUrl: String): String {
        lastValidUntil = validUntil
        lastState = state
        return "https://bank.example/login"
    }

    override suspend fun createSession(code: String): BankSession {
        lastCode = code
        return session
    }

    override suspend fun transactions(accountUid: String, dateFrom: LocalDate): List<BankTransactionDto> {
        dateFromByUid[accountUid] = dateFrom
        return transactionsByUid[accountUid].orEmpty()
    }

    override suspend fun deleteSession(sessionId: String) {
        if (failDelete) throw BankException.Network(java.io.IOException())
        deleted += sessionId
    }
}

fun dto(
    amount: String = "12.50",
    indicator: String = "DBIT",
    status: String = "BOOK",
    id: String? = null,
    ref: String? = null,
    booking: String? = "2026-03-12",
    transaction: String? = null,
    creditor: String? = null,
    remittance: List<String> = emptyList(),
    currency: String = "EUR",
) = BankTransactionDto(
    entryReference = ref, transactionId = id, transactionAmount = BankAmount(amount, currency), creditDebitIndicator = indicator,
    status = status, bookingDate = booking, transactionDate = transaction, creditor = creditor?.let { BankParty(it) }, remittanceInformation = remittance,
)

/** JSON reading for the tests. org.json is not available in plain JVM tests. */
fun jobj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

fun JsonObject.lng(key: String): Long = getValue(key).jsonPrimitive.content.toLong()
