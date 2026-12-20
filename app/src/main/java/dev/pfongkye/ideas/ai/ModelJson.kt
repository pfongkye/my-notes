package dev.pfongkye.ideas.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads the JSON a small on-device model writes. Cloud providers return schema-constrained JSON, but a 2B model
 * often adds a sentence before the object, wraps it in a code fence, quotes a list as a string or leaves
 * a key out. These helpers accept that and the parsers still reject a reply with no usable content.
 */
internal object ModelJson {
    private val json = Json { isLenient = true }

    /** The first JSON object in [raw], ignoring text and code fences around it. Null when there is none. */
    fun extractObject(raw: String): JsonObject? {
        val text = raw.trim()
        decode(text)?.let { return it }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return decode(text.substring(start, end + 1))
    }

    private fun decode(text: String): JsonObject? =
        try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        }

    /** A string value. A list of strings is joined by line breaks. Anything else, including a JSON null, is null. */
    fun text(element: JsonElement?): String? = when (element) {
        is JsonArray -> element.mapNotNull { text(it) }.joinToString("\n").ifEmpty { null }
        is JsonPrimitive -> if (element is JsonNull || !element.isString) null else element.content
        else -> null
    }

    /** A list of strings. A single string is split at line breaks, and at commas when [splitAtCommas], so a model that answers "a, b" or "- a\n- b" still works. */
    fun strings(element: JsonElement?, splitAtCommas: Boolean = false): List<String> = when (element) {
        is JsonArray -> element.mapNotNull { text(it) }
        is JsonPrimitive -> if (element is JsonNull || !element.isString) emptyList() else element.content.lines().flatMap { line ->
            val item = line.trim().removePrefix("-").removePrefix("*").trim()
            if (splitAtCommas) item.split(',') else listOf(item)
        }
        else -> emptyList()
    }
}
