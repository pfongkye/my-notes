package dev.pfongkye.ideas.ai

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Shared by the image readers: the reply schema, the size guard and the reply parser. */
object ImageContentParser {
    /** An inline request is limited to 20 MB in total. Base64 adds a third, so the file stays under 14 MB. */
    const val MAX_INLINE_FILE_BYTES = 14L * 1024 * 1024

    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put("text", buildJsonObject { put("type", "string") })
                put("mermaid", buildJsonObject { put("type", buildJsonArray { add(JsonPrimitive("string")); add(JsonPrimitive("null")) }) })
            },
        )
        put("required", buildJsonArray { add(JsonPrimitive("text")); add(JsonPrimitive("mermaid")) })
        put("additionalProperties", false)
    }

    @Serializable
    private class Reply(val text: String? = null, val mermaid: String? = null)

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(raw: String, provider: Provider, model: String): ImageContent {
        val reply = try {
            json.decodeFromString<Reply>(raw.trim().removePrefix("```json").removeSuffix("```").trim())
        } catch (_: Exception) {
            throw AiException.InvalidOutput("The reply was not valid JSON")
        }
        val text = reply.text ?: throw AiException.InvalidOutput("The reply has no text field")
        return ImageContent(text.trim(), reply.mermaid?.let(::cleanMermaid)?.takeIf { it.isNotBlank() }, provider, model)
    }

    /** Models sometimes wrap the source in a code fence even when told not to. */
    private fun cleanMermaid(source: String): String =
        source.trim().removePrefix("```mermaid").removePrefix("```").removeSuffix("```").trim()
}
