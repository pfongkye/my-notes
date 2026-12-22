package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GEMINI_BASE_URL
import dev.pfongkye.ideas.ai.openai.OPENAI_BASE_URL
import dev.pfongkye.ideas.ai.openrouter.OPENROUTER_BASE_URL
import okhttp3.Request

/** The outcome of a key check. It holds no key and no response body. */
sealed interface KeyTestResult {
    /** The provider accepted the key. */
    data object Valid : KeyTestResult

    /** No key is saved for this provider. */
    data object NoKey : KeyTestResult

    /** "Privacy: on-device only" is on, so nothing was sent. */
    data object Blocked : KeyTestResult

    /** The provider answered 401, 403 or (Gemini) 400: the key is wrong or revoked. */
    data class Rejected(val code: Int) : KeyTestResult

    /** The provider could not be reached. */
    data object Offline : KeyTestResult

    /** The provider answered with another error, such as a rate limit or a server error. The key may be fine. */
    data class ProviderProblem(val code: Int) : KeyTestResult

    data object Failed : KeyTestResult
}

/**
 * Checks a saved key with one cheap metadata request that costs nothing and carries no capture content:
 * OpenRouter `GET /api/v1/key`, OpenAI `GET /v1/models`, Gemini `GET /v1beta/models`. The key goes only into the
 * request header, through [CloudGateway.sendKeyTest].
 */
class KeyTester(
    private val gateway: CloudGateway,
    private val openRouterBase: String = OPENROUTER_BASE_URL,
    private val openAiBase: String = OPENAI_BASE_URL,
    private val geminiBase: String = GEMINI_BASE_URL,
) {
    suspend fun test(provider: Provider): KeyTestResult = try {
        gateway.sendKeyTest(provider) { key -> request(provider, key) }
        KeyTestResult.Valid
    } catch (e: AiException) {
        when (e) {
            is AiException.MissingApiKey -> KeyTestResult.NoKey
            is AiException.CloudBlocked -> KeyTestResult.Blocked
            is AiException.Network -> KeyTestResult.Offline
            is AiException.Http ->
                if (e.code == 401 || e.code == 403 || (provider == Provider.GEMINI && e.code == 400)) {
                    KeyTestResult.Rejected(e.code)
                } else {
                    KeyTestResult.ProviderProblem(e.code)
                }
            else -> KeyTestResult.Failed
        }
    }

    private fun request(provider: Provider, key: String): Request {
        val builder = Request.Builder()
        when (provider) {
            Provider.OPENROUTER -> builder.url("${openRouterBase.trimEnd('/')}/v1/key").header("Authorization", "Bearer $key")
            Provider.OPENAI -> builder.url("${openAiBase.trimEnd('/')}/v1/models").header("Authorization", "Bearer $key")
            Provider.GEMINI -> builder.url("${geminiBase.trimEnd('/')}/v1beta/models?pageSize=1").header("x-goog-api-key", key)
        }
        return builder.get().build()
    }
}
