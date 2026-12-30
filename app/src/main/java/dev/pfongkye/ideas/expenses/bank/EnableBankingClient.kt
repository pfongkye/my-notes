package dev.pfongkye.ideas.expenses.bank

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.time.LocalDate

const val ENABLE_BANKING_BASE_URL = "https://api.enablebanking.com"

/** The calls of the Enable Banking API the app uses. The real one talks HTTP, tests use a fake. */
interface EnableBankingClient {
    suspend fun aspsps(country: String = "FR"): List<Aspsp>

    /** Starts the bank login and returns the page the user must open. */
    suspend fun startAuth(aspsp: Aspsp, validUntil: Instant, state: String, redirectUrl: String): String

    /** Trades the `code` of the redirect for a session. */
    suspend fun createSession(code: String): BankSession

    /** Every transaction of [accountUid] since [dateFrom], all pages. */
    suspend fun transactions(accountUid: String, dateFrom: LocalDate): List<BankTransactionDto>

    suspend fun deleteSession(sessionId: String)
}

/**
 * [EnableBankingClient] over OkHttp. [baseUrl] is a parameter so tests can use a MockWebServer. A new token is signed
 * for each call, and nothing from a request or a reply is logged.
 */
class OkHttpEnableBankingClient(
    private val http: OkHttpClient,
    private val applicationId: String,
    private val signer: JwtSigner,
    private val baseUrl: String = ENABLE_BANKING_BASE_URL,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) : EnableBankingClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()

    override suspend fun aspsps(country: String): List<Aspsp> =
        decode<AspspsReply>(call(builder("/aspsps") { addQueryParameter("country", country) }.get().build())).aspsps

    override suspend fun startAuth(aspsp: Aspsp, validUntil: Instant, state: String, redirectUrl: String): String {
        val body = buildJsonObject {
            put("access", buildJsonObject { put("valid_until", ConsentValidity.format(validUntil)) })
            put("aspsp", buildJsonObject {
                put("name", aspsp.name)
                put("country", aspsp.country.ifEmpty { "FR" })
            })
            put("state", state)
            put("redirect_url", redirectUrl)
            put("psu_type", "personal")
        }
        val url = decode<AuthReply>(call(builder("/auth").post(body.toString().toRequestBody(jsonType)).build())).url
        return url?.takeIf { it.isNotBlank() } ?: throw BankException.InvalidReply()
    }

    override suspend fun createSession(code: String): BankSession {
        val body = JsonObject(mapOf("code" to JsonPrimitive(code)))
        return decode(call(builder("/sessions").post(body.toString().toRequestBody(jsonType)).build()))
    }

    override suspend fun transactions(accountUid: String, dateFrom: LocalDate): List<BankTransactionDto> {
        val all = mutableListOf<BankTransactionDto>()
        var key: String? = null
        var pages = 0
        do {
            val reply = decode<TransactionsReply>(
                call(
                    builder("/accounts/${encodeSegment(accountUid)}/transactions") {
                        addQueryParameter("date_from", dateFrom.toString())
                        key?.let { addQueryParameter("continuation_key", it) }
                    }.get().build(),
                ),
            )
            all += reply.transactions
            key = reply.continuationKey?.takeIf { it.isNotEmpty() }
        } while (key != null && ++pages < MAX_PAGES)
        return all
    }

    override suspend fun deleteSession(sessionId: String) {
        call(builder("/sessions/${encodeSegment(sessionId)}").delete().build(), allowNotFound = true)
    }

    private fun encodeSegment(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun builder(path: String, query: okhttp3.HttpUrl.Builder.() -> Unit = {}): Request.Builder {
        val url = (baseUrl.trimEnd('/') + path.substringBefore('?')).toHttpUrl().newBuilder().apply(query).build()
        val token = EnableBankingJwt.build(applicationId, signer, nowSeconds())
        return Request.Builder().url(url).header("Authorization", "Bearer $token").header("Accept", "application/json")
    }

    private suspend fun call(request: Request, allowNotFound: Boolean = false): String = withContext(Dispatchers.IO) {
        try {
            http.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (response.isSuccessful || (allowNotFound && response.code == 404)) return@use text
                throw failure(response.code, text)
            }
        } catch (e: IOException) {
            // The message of an IOException can hold the URL, which has the session id or account uid.
            throw BankException.Network(IOException(e.javaClass.simpleName))
        }
    }

    private fun failure(code: Int, body: String): BankException {
        val expired = body.contains("EXPIRED", ignoreCase = true) || body.contains("REVOKED", ignoreCase = true) ||
            body.contains("CLOSED", ignoreCase = true)
        return when {
            code == 429 -> BankException.RateLimited()
            (code == 401 || code == 403 || code == 422) && expired -> BankException.ConsentExpired()
            code == 401 || code == 403 -> BankException.Unauthorized(code)
            else -> BankException.Http(code)
        }
    }

    private inline fun <reified T> decode(text: String): T = try {
        json.decodeFromString<T>(text)
    } catch (_: Exception) {
        throw BankException.InvalidReply()
    }

    private companion object {
        /** A bank that never ends its pages must not keep the sync running forever. */
        const val MAX_PAGES = 100
    }
}
