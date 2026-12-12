package dev.pfongkye.ideas.ai

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object IdeaDraftParser {
    const val MAX_TAGS = 8

    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private class Raw(
        val title: String? = null,
        val summary: String? = null,
        @SerialName("body_md") val bodyMd: String? = null,
        val tags: List<String>? = null,
        @SerialName("open_questions") val openQuestions: List<String>? = null,
    )

    /** Parses and validates the model's JSON. Throws [AiException.InvalidOutput] when unusable. */
    fun parse(text: String): IdeaDraft {
        val raw = try {
            json.decodeFromString<Raw>(text)
        } catch (_: Exception) {
            throw AiException.InvalidOutput("The model did not return valid JSON")
        }
        val title = raw.title?.trim().orEmpty()
        val body = raw.bodyMd?.trim().orEmpty()
        if (title.isEmpty()) throw AiException.InvalidOutput("The model returned no title")
        if (body.isEmpty()) throw AiException.InvalidOutput("The model returned no body")
        return IdeaDraft(
            title = title,
            summary = raw.summary?.trim().orEmpty(),
            bodyMd = body,
            tags = raw.tags.orEmpty().map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                .distinct().take(MAX_TAGS),
            openQuestions = raw.openQuestions.orEmpty().map { it.trim() }.filter { it.isNotEmpty() },
        )
    }

    /** JSON schema shared by both providers. Valid for OpenAI strict mode and for Gemini. */
    val schema = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put("title", stringSchema())
                put("summary", stringSchema())
                put("body_md", stringSchema())
                put("tags", stringArraySchema())
                put("open_questions", stringArraySchema())
            },
        )
        put("required", requiredFields())
        put("additionalProperties", false)
    }

    private fun stringSchema() = buildJsonObject { put("type", "string") }

    private fun stringArraySchema() = buildJsonObject {
        put("type", "array")
        put("items", stringSchema())
    }

    private fun requiredFields(): JsonArray = buildJsonArray {
        listOf("title", "summary", "body_md", "tags", "open_questions").forEach { add(JsonPrimitive(it)) }
    }
}
