package dev.pfongkye.ideas.ai.openai

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingLimits
import dev.pfongkye.ideas.ai.EmbeddingResult
import dev.pfongkye.ideas.ai.Provider
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The reply of `/embeddings` on OpenAI and on OpenRouter, which copies the OpenAI shape. */
@Serializable
internal class EmbeddingsReply(val data: List<Item> = emptyList(), val usage: Usage? = null) {
    @Serializable
    class Item(val index: Int = 0, val embedding: List<Float> = emptyList())

    @Serializable
    class Usage(val prompt_tokens: Int? = null)

    /** Vectors in input order. Throws [AiException.InvalidOutput] when the count or the sizes do not fit [expected]. */
    fun vectors(expected: Int, provider: String): List<FloatArray> =
        EmbeddingLimits.check(data.sortedBy { it.index }.map { it.embedding.toFloatArray() }, expected, provider)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun parse(body: String, provider: String): EmbeddingsReply = try {
            json.decodeFromString(body)
        } catch (_: Exception) {
            throw AiException.InvalidOutput("Unreadable reply from $provider")
        }
    }
}

/** Embeddings with OpenAI: `POST /v1/embeddings` with `{"model","input":[...],"encoding_format":"float"}`. */
class OpenAiEmbeddingClient(
    private val gateway: CloudGateway,
    private val config: AiConfig,
    private val baseUrl: String = OPENAI_BASE_URL,
) : EmbeddingClient {
    override suspend fun embed(texts: List<String>): EmbeddingResult {
        val model = config.model(Capability.EMBEDDINGS, Provider.OPENAI)
        val vectors = ArrayList<FloatArray>(texts.size)
        var tokens: Int? = null
        for (batch in texts.chunked(EmbeddingLimits.BATCH_SIZE)) {
            val body = buildJsonObject {
                put("model", model)
                put("input", buildJsonArray { batch.forEach { add(JsonPrimitive(EmbeddingLimits.clip(it))) } })
                put("encoding_format", "float")
            }.toString().toRequestBody("application/json".toMediaType())
            val response = gateway.send(Capability.EMBEDDINGS, Provider.OPENAI) { key ->
                Request.Builder()
                    .url("${baseUrl.trimEnd('/')}/v1/embeddings")
                    .header("Authorization", "Bearer $key")
                    .post(body)
                    .build()
            }
            val reply = EmbeddingsReply.parse(response.body, "OpenAI")
            vectors += reply.vectors(batch.size, "OpenAI")
            reply.usage?.prompt_tokens?.let { tokens = (tokens ?: 0) + it }
        }
        return EmbeddingResult(vectors, tokens)
    }
}
