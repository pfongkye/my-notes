package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

const val GEMINI_BASE_URL = "https://generativelanguage.googleapis.com"

internal val geminiJson = Json { ignoreUnknownKeys = true }

internal fun geminiRequest(baseUrl: String, model: String, apiKey: String, body: JsonObject): Request =
    Request.Builder()
        .url("${baseUrl.trimEnd('/')}/v1beta/models/$model:generateContent")
        .header("x-goog-api-key", apiKey)
        .post(body.toString().toRequestBody("application/json".toMediaType()))
        .build()

@Serializable
internal class GeminiReply(
    val candidates: List<Candidate> = emptyList(),
    val promptFeedback: PromptFeedback? = null,
) {
    @Serializable
    class Candidate(val content: Content? = null, val finishReason: String? = null)

    @Serializable
    class Content(val parts: List<Part> = emptyList())

    @Serializable
    class Part(val text: String? = null)

    @Serializable
    class PromptFeedback(val blockReason: String? = null)
}

/** Returns the text of the first candidate, or throws [AiException.InvalidOutput]. */
internal fun parseGeminiText(body: String): String {
    val reply = try {
        geminiJson.decodeFromString<GeminiReply>(body)
    } catch (_: Exception) {
        throw AiException.InvalidOutput("Unreadable reply from Gemini")
    }
    if (reply.promptFeedback?.blockReason != null) {
        throw AiException.InvalidOutput("Gemini blocked the request")
    }
    val candidate = reply.candidates.firstOrNull() ?: throw AiException.InvalidOutput("Gemini returned no answer")
    val finish = candidate.finishReason
    if (finish != null && finish != "STOP") {
        throw AiException.InvalidOutput("Gemini stopped early ($finish)")
    }
    val text = candidate.content?.parts?.mapNotNull { it.text }?.joinToString("").orEmpty()
    if (text.isBlank()) throw AiException.InvalidOutput("Gemini returned an empty answer")
    return text
}
