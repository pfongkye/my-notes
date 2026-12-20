package dev.pfongkye.ideas.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object IdeaDraftParser {
    const val MAX_TAGS = 8

    /**
     * Parses and validates the model's JSON. Tolerates what on-device models produce (see [ModelJson]).
     * Throws [AiException.InvalidOutput] when there is no object, or no title or body.
     */
    fun parse(text: String): IdeaDraft {
        val obj = ModelJson.extractObject(text) ?: throw AiException.InvalidOutput("The model did not return valid JSON")
        val title = ModelJson.text(obj["title"])?.trim().orEmpty()
        val body = ModelJson.text(obj["body_md"])?.trim().orEmpty()
        if (title.isEmpty()) throw AiException.InvalidOutput("The model returned no title")
        if (body.isEmpty()) throw AiException.InvalidOutput("The model returned no body")
        return IdeaDraft(
            title = title,
            summary = ModelJson.text(obj["summary"])?.trim().orEmpty(),
            bodyMd = body,
            tags = ModelJson.strings(obj["tags"], splitAtCommas = true).map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }
                .distinct().take(MAX_TAGS),
            openQuestions = ModelJson.strings(obj["open_questions"]).map { it.trim() }.filter { it.isNotEmpty() },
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
