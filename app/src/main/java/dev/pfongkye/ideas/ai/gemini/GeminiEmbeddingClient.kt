package dev.pfongkye.ideas.ai.gemini

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.ai.Provider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Embeddings with the Gemini API: `POST /v1beta/models/{model}:batchEmbedContents` with one request per text, as the
 * official SDK does for the Developer API (googleapis/python-genai `_embed_content`). The reply is
 * `{"embeddings":[{"values":[...]}]}`. No task type is sent: the models accept none or ignore it, and the same
 * vectors must serve a query and a card.
 */
class GeminiEmbeddingClient(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = GEMINI_BASE_URL,
) : EmbeddingClient {
    @Serializable
    private class Reply(val embeddings: List<Embedding> = emptyList()) {
        @Serializable
        class Embedding(val values: List<Float> = emptyList())
    }

    override suspend fun embed(texts: List<String>): EmbeddingResult {
        val model = config.model(Capability.EMBEDDINGS, Provider.GEMINI).trim().removePrefix("models/")
        val vectors = ArrayList<FloatArray>(texts.size)
        for (batch in texts.chunked(EmbeddingLimits.BATCH_SIZE)) {
            val body = buildJsonObject {
                put(
                    "requests",
                    buildJsonArray {
                        batch.forEach { text ->
                            add(
                                buildJsonObject {
                                    put("model", "models/$model")
                                    put("content", buildJsonObject { put("parts", buildJsonArray { add(buildJsonObject { put("text", EmbeddingLimits.clip(text)) }) }) })
                                },
                            )
                        }
                    },
                )
            }.toString().toRequestBody("application/json".toMediaType())
            val response = gateway.send(Capability.EMBEDDINGS, Provider.GEMINI) { key ->
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1beta/models/$model:batchEmbedContents")
                    .header("x-goog-api-key", key)
                    .post(body)
                    .build()
            }
            val reply = try {
                geminiJson.decodeFromString<Reply>(response.body)
            } catch (_: Exception) {
                throw AiException.InvalidOutput("Unreadable reply from Gemini")
            }
            vectors += EmbeddingLimits.check(reply.embeddings.map { it.values.toFloatArray() }, batch.size, "Gemini")
        }
        // The batch endpoint does not report the tokens it read.
        return EmbeddingResult(vectors, tokens = null)
    }
}
