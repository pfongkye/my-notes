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
     * Throws [AiException.InvalidOutput] when there is no object, or no title and no body.
     * A reply cut off before its object was closed is invalid too, unless [allowTruncated] (on-device only): the cloud
     * structurers keep the strict behaviour, so the pipeline retries a cut-off reply instead of keeping half a card.
     */
    fun parse(text: String, allowTruncated: Boolean = false): IdeaDraft {
        val lenient = ModelJson.extractObjectLenient(text)
        if (lenient == null) {
            // Distinguish "no JSON at all" from "JSON with nothing usable" for the message only.
            if (ModelJson.extractObject(text) != null) throw AiException.InvalidOutput("The model returned no title")
            throw AiException.InvalidOutput("The model did not return valid JSON")
        }
        if (lenient.truncated && !allowTruncated) throw AiException.InvalidOutput("The model reply was cut off")
        val obj = lenient.obj
        val title = ModelJson.text(obj["title"])?.trim().orEmpty()
        val body = ModelJson.text(obj["body_md"])?.trim().orEmpty()
        // A complete object needs both. A card cut off before its title or body is still worth keeping when the other is there.
        if (!lenient.truncated) {
            if (title.isEmpty()) throw AiException.InvalidOutput("The model returned no title")
            if (body.isEmpty()) throw AiException.InvalidOutput("The model returned no body")
        }
        val shownTitle = title.ifEmpty { body.lineSequence().first().trim().trimStart('#', ' ').take(MAX_DERIVED_TITLE) }
        val shownBody = body.ifEmpty { ModelJson.text(obj["summary"])?.trim().orEmpty().ifEmpty { title } }
        return IdeaDraft(
            title = shownTitle,
            summary = ModelJson.text(obj["summary"])?.trim().orEmpty(),
            bodyMd = shownBody,
            tags = ModelJson.strings(obj["tags"], splitAtCommas = true).map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }
                .distinct().take(MAX_TAGS),
            openQuestions = ModelJson.strings(obj["open_questions"]).map { it.trim() }.filter { it.isNotEmpty() },
            truncated = lenient.truncated,
        )
    }

    private const val MAX_DERIVED_TITLE = 80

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
