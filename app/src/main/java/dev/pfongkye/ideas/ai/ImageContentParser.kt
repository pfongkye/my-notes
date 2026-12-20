package dev.pfongkye.ideas.ai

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

    /** Tolerates what on-device models produce (see [ModelJson]). Throws [AiException.InvalidOutput] without a text field. */
    fun parse(raw: String, provider: String, model: String): ImageContent {
        val obj = ModelJson.extractObject(raw) ?: throw AiException.InvalidOutput("The reply was not valid JSON")
        val text = ModelJson.text(obj["text"]) ?: throw AiException.InvalidOutput("The reply has no text field")
        val mermaid = ModelJson.text(obj["mermaid"])?.let(::cleanMermaid)?.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        return ImageContent(text.trim(), mermaid, provider, model)
    }

    /**
     * The reply of the on-device text pass: plain lines. A model that answers with the old JSON object anyway
     * is read through its "text" field. Code fences are removed. Never throws: an empty reply means no text.
     */
    fun parsePlainText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            ModelJson.extractObject(trimmed)?.let { obj -> ModelJson.text(obj["text"])?.let { return it.trim() } }
        }
        val lines = trimmed.lines().filterNot { it.trim().startsWith("```") }
        return lines.joinToString("\n") { it.trimEnd() }.trim()
    }

    /** Models sometimes wrap the source in a code fence even when told not to. */
    private fun cleanMermaid(source: String): String =
        source.trim().removePrefix("```mermaid").removePrefix("```").removeSuffix("```").trim()
}
