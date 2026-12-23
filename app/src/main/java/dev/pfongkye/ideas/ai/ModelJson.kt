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

    /** An object read from a reply, and whether the reply ended before the object was closed. */
    class Lenient(val obj: JsonObject, val truncated: Boolean)

    /**
     * Like [extractObject], but also repairs what a small model gets wrong: a reply cut off in the middle of a
     * string or object, raw line breaks inside strings, trailing commas, and text (even a copy of the input, with
     * braces of its own) before the object. Of the objects that have a title or a body, the last one wins, because
     * the card comes after any echoed input. Null when there is no such object.
     */
    fun extractObjectLenient(raw: String, accept: (JsonObject) -> Boolean = ::hasCardText): Lenient? {
        val text = raw.trim()
        decode(text)?.let { if (accept(it)) return Lenient(it, false) }
        var best: Lenient? = null
        var from = text.indexOf('{')
        while (from >= 0) {
            val repaired = repair(text, from)
            val obj = repaired?.let { decode(it.json) }
            if (obj != null && accept(obj)) {
                best = Lenient(obj, repaired.truncated)
                from = text.indexOf('{', repaired.end)
            } else {
                from = text.indexOf('{', from + 1)
            }
        }
        return best
    }

    private fun hasCardText(obj: JsonObject) = text(obj["title"]).orEmpty().isNotBlank() || text(obj["body_md"]).orEmpty().isNotBlank()

    private class Repaired(val json: String, val end: Int, val truncated: Boolean)

    private class Frame(val isObject: Boolean, var memberStart: Int, var expectKey: Boolean = isObject, var haveColon: Boolean = false)

    /** Copies the object that starts at [start], fixing the problems above. Null when [start] is not an object. */
    private fun repair(text: String, start: Int): Repaired? {
        val out = StringBuilder()
        val stack = ArrayList<Frame>()
        var inString = false
        var escaped = false
        var i = start
        while (i < text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> { out.append(c); escaped = false }
                    c == '\\' -> { out.append(c); escaped = true }
                    c == '"' -> { out.append(c); inString = false }
                    c == '\n' -> out.append("\\n")
                    c == '\r' -> Unit
                    c == '\t' -> out.append("\\t")
                    c < ' ' -> Unit
                    else -> out.append(c)
                }
                i++
                continue
            }
            val top = stack.lastOrNull()
            when (c) {
                '"' -> { out.append(c); inString = true }
                '{', '[' -> {
                    stack += Frame(c == '{', out.length + 1)
                    out.append(c)
                }
                '}', ']' -> {
                    if (top == null || top.isObject != (c == '}')) return null
                    dropTrailingComma(out)
                    out.append(c)
                    stack.removeAt(stack.lastIndex)
                    if (stack.isEmpty()) return Repaired(out.toString(), i + 1, false)
                }
                ',' -> {
                    out.append(c)
                    if (top != null) { top.memberStart = out.length; if (top.isObject) { top.expectKey = true; top.haveColon = false } }
                }
                ':' -> { out.append(c); if (top != null && top.isObject) { top.haveColon = true; top.expectKey = false } }
                else -> {
                    if (stack.isEmpty()) return null
                    out.append(c)
                }
            }
            i++
        }
        if (stack.isEmpty()) return null
        // The reply ended inside the object. Close what is open, dropping a member that has no value yet.
        if (escaped && out.isNotEmpty()) out.setLength(out.length - 1)
        // A \u escape cut after fewer than four hex digits is not valid JSON: drop it.
        if (inString) partialEscape.find(out)?.let { out.setLength(it.groups[1]!!.range.first) }
        if (inString) out.append('"')
        val top = stack.last()
        val cutKey = top.isObject && top.expectKey && out.length > top.memberStart
        if (cutKey) out.setLength(top.memberStart)
        else if (top.isObject && out.trimEnd().endsWith(":")) out.append("null")
        for (frame in stack.asReversed()) {
            dropTrailingComma(out)
            out.append(if (frame.isObject) '}' else ']')
        }
        return Repaired(out.toString(), text.length, true)
    }

    private val partialEscape = Regex("""(?<!\\)(?:\\\\)*(\\u[0-9a-fA-F]{0,3})$""")

    private fun dropTrailingComma(out: StringBuilder) {
        var n = out.length
        while (n > 0 && out[n - 1].isWhitespace()) n--
        if (n > 0 && out[n - 1] == ',') out.setLength(n - 1) else out.setLength(n)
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
