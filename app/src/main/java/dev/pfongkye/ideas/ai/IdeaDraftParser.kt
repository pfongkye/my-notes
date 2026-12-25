package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.tasks.DateResolver
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object IdeaDraftParser {
    const val MAX_TAGS = 8
    const val MAX_TASKS = 30

    /**
     * Parses and validates the model's JSON. Tolerates what on-device models produce (see [ModelJson]).
     * Throws [AiException.InvalidOutput] when there is no object, or no title and no body.
     * A reply cut off before its object was closed is invalid too, unless [allowTruncated] (on-device only): the cloud
     * structurers keep the strict behaviour, so the pipeline retries a cut-off reply instead of keeping half a card.
     *
     * With a [content] of kind TODO or NOTE the draft also gets the tasks and the event of the reply, with their
     * dates resolved against the capture time and zone of [content] (see [DateResolver]). Tasks and event never
     * make a parse fail: whatever cannot be read is left out and the draft is a plain card.
     */
    fun parse(text: String, allowTruncated: Boolean = false, content: CaptureContent? = null): IdeaDraft {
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
        val extras = if (content != null && content.kind != CardKind.IDEA) readExtras(obj, content) else null
        return IdeaDraft(
            title = shownTitle,
            summary = ModelJson.text(obj["summary"])?.trim().orEmpty(),
            bodyMd = shownBody,
            tags = ModelJson.strings(obj["tags"], splitAtCommas = true).map { it.trim().trimStart('#').lowercase() }.filter { it.isNotEmpty() }
                .distinct().take(MAX_TAGS),
            openQuestions = ModelJson.strings(obj["open_questions"]).map { it.trim() }.filter { it.isNotEmpty() },
            truncated = lenient.truncated,
            tasks = extras?.first.orEmpty(),
            event = extras?.second,
        )
    }

    private fun readExtras(obj: JsonObject, content: CaptureContent): Pair<List<TaskDraft>, EventDraft?> {
        val zone = content.zoneId()
        val at = java.time.Instant.ofEpochMilli(content.capturedAt)
        val tasks = try {
            readTasks(obj["tasks"], at, zone)
        } catch (_: Exception) {
            emptyList()
        }
        val event = try {
            readEvent(obj["event"], at, zone)
        } catch (_: Exception) {
            null
        }
        return tasks to event
    }

    private fun readTasks(element: JsonElement?, at: java.time.Instant, zone: java.time.ZoneId): List<TaskDraft> {
        val items: List<JsonElement> = when (element) {
            is JsonArray -> element
            is JsonObject -> listOf(element)
            // One string, or a string of lines: each line is a task without a date.
            is JsonPrimitive -> ModelJson.strings(element).map { JsonPrimitive(it) }
            else -> emptyList()
        }
        return items.mapNotNull { item ->
            val (text, due, dueText) = when (item) {
                is JsonObject -> Triple(
                    ModelJson.text(item["text"] ?: item["task"] ?: item["title"]),
                    ModelJson.text(item["due"]),
                    ModelJson.text(item["due_text"]),
                )
                is JsonPrimitive -> Triple(ModelJson.text(item), null, null)
                else -> return@mapNotNull null
            }
            val clean = text?.trim()?.removePrefix("- ")?.removePrefix("* ")?.removePrefix("[ ]")?.trim().orEmpty()
            if (clean.isEmpty()) return@mapNotNull null
            val resolved = DateResolver.resolve(due, dueText, at, zone)
            TaskDraft(clean, resolved?.epochMs, resolved?.hasTime ?: false)
        }.take(MAX_TASKS)
    }

    private fun readEvent(element: JsonElement?, at: java.time.Instant, zone: java.time.ZoneId): EventDraft? {
        val obj = element as? JsonObject ?: return null
        val start = DateResolver.resolve(ModelJson.text(obj["start"]), null, at, zone) ?: return null
        val end = DateResolver.resolve(ModelJson.text(obj["end"]), null, at, zone)?.takeIf { it.epochMs > start.epochMs }
        val flag = (obj["all_day"] as? JsonPrimitive)?.content?.trim()?.lowercase() == "true"
        val allDay = flag || !start.hasTime
        return EventDraft(start.epochMs, end?.epochMs, allDay, ModelJson.text(obj["text"])?.trim()?.ifEmpty { null })
    }

    private const val MAX_DERIVED_TITLE = 80

    /** The schema for [kind]: the original one for an idea, [schemaV3] for a TODO or a NOTE. */
    fun schemaFor(kind: CardKind): JsonObject = if (kind == CardKind.IDEA) schema else schemaV3

    /**
     * Schema of prompt v3: [schema] plus `tasks` and `event`. Valid for OpenAI strict mode: every property is
     * required and objects forbid extra keys. Nothing is nullable, so "no date" is an empty string and "no event" is
     * an event with an empty `start`.
     */
    val schemaV3: JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put("title", stringSchema())
                put("summary", stringSchema())
                put("body_md", stringSchema())
                put("tags", stringArraySchema())
                put("open_questions", stringArraySchema())
                put(
                    "tasks",
                    buildJsonObject {
                        put("type", "array")
                        put("items", closedObject("text" to stringSchema(), "due" to stringSchema(), "due_text" to stringSchema()))
                    },
                )
                put(
                    "event",
                    closedObject(
                        "start" to stringSchema(),
                        "end" to stringSchema(),
                        "all_day" to buildJsonObject { put("type", "boolean") },
                        "text" to stringSchema(),
                    ),
                )
            },
        )
        put("required", buildJsonArray { listOf("title", "summary", "body_md", "tags", "open_questions", "tasks", "event").forEach { add(JsonPrimitive(it)) } })
        put("additionalProperties", false)
    }

    private fun closedObject(vararg fields: Pair<String, JsonObject>) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject { fields.forEach { (name, schema) -> put(name, schema) } })
        put("required", buildJsonArray { fields.forEach { add(JsonPrimitive(it.first)) } })
        put("additionalProperties", false)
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
