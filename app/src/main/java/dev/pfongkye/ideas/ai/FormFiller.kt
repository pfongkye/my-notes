package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.TargetKind
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the model said to put in one target. Not checked yet: see `FillValidator`. [quote] is the words it says the value comes from. */
data class RawFill(val targetId: String, val value: String, val quote: String = "")

/**
 * The voice filling step: [transcript] of what the user said and the [targets] of the form in, the fills out. Only the
 * transcript and the labels (and option labels) of the targets reach a model: no rectangle, no current value, no page.
 * Returns an entry only for what the model says was spoken about. The result must go through `FillValidator`.
 * Throws [AiException.InvalidOutput] when no usable answer came, even after the retry.
 */
interface FormFiller {
    suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?): List<RawFill>
}

/**
 * A [FormFiller] that runs on the device and may also be told who the saved details of the user are about. Only
 * [people] reaches the model: names and roles such as `Paul (child)`, no value and no field name. A cloud filler does not
 * implement this, so the saved details cannot reach a provider through this path.
 */
interface ProfileAwareFormFiller : FormFiller {
    suspend fun fill(transcript: String, targets: List<FillTarget>, language: String?, people: List<String>): List<RawFill>
}

/** The text a model reads and the JSON it must answer with. Pure. */
object FormFillWire {
    /** At most this many targets in one call, from one page. */
    const val MAX_TARGETS_PER_CALL = 30

    /** JSON schema of the answer. Valid for OpenAI strict mode, for Gemini and for constrained decoding on the device. */
    val schema: JsonObject = buildJsonObject {
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                put(
                    "fills",
                    buildJsonObject {
                        put("type", "array")
                        put(
                            "items",
                            buildJsonObject {
                                put("type", "object")
                                put(
                                    "properties",
                                    buildJsonObject {
                                        listOf("targetId", "value", "quote").forEach { put(it, buildJsonObject { put("type", "string") }) }
                                    },
                                )
                                put("required", buildJsonArray { listOf("targetId", "value", "quote").forEach { add(JsonPrimitive(it)) } })
                                put("additionalProperties", false)
                            },
                        )
                    },
                )
            },
        )
        put("required", buildJsonArray { add(JsonPrimitive("fills")) })
        put("additionalProperties", false)
    }

    /** One line of the FIELDS list: `id | kind | label` and, for a choice, `| options: a; b`. */
    fun describe(target: FillTarget): String {
        fun clean(s: String) = s.replace('|', '/').replace(Regex("\\s+"), " ").trim()
        val choice = target.kind != TargetKind.TEXT
        return buildString {
            append(target.id).append(" | ").append(if (choice) "choice" else "text").append(" | ").append(clean(target.label))
            if (choice && target.options.isNotEmpty()) append(" | options: ").append(target.options.joinToString("; ") { clean(it.label) })
        }
    }

    fun describe(targets: List<FillTarget>): String = targets.joinToString("\n") { describe(it) }

    /** The user message of a cloud call. */
    fun userMessage(transcript: String, targets: List<FillTarget>): String =
        "## Fields\n${describe(targets)}\n\n## Transcript\n${transcript.trim()}"

    /**
     * Splits [targets] into calls: from one page at a time, at most [maxTargets] each, and each small enough that
     * [transcriptChars] plus the field lines fit [maxInputChars]. Order is kept. Throws [AiException.OnDeviceInputTooLong]
     * when the transcript alone leaves no room for one field.
     */
    fun chunk(targets: List<FillTarget>, transcriptChars: Int, maxInputChars: Int, maxTargets: Int = MAX_TARGETS_PER_CALL): List<List<FillTarget>> {
        val out = mutableListOf<List<FillTarget>>()
        var current = mutableListOf<FillTarget>()
        var size = transcriptChars
        for (t in targets) {
            val line = describe(t).length + 1
            if (transcriptChars + line > maxInputChars) throw AiException.OnDeviceInputTooLong()
            val full = current.size >= maxTargets || size + line > maxInputChars
            val otherPage = current.isNotEmpty() && current.last().page != t.page
            if (current.isNotEmpty() && (full || otherPage)) {
                out += current
                current = mutableListOf()
                size = transcriptChars
            }
            current += t
            size += line
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    class Parsed(val fills: List<RawFill>, val truncated: Boolean)

    /**
     * Reads a reply leniently: text around the object, a code fence, a bare array, `id` for `targetId`, numbers for
     * values, and a reply cut off in the middle (the entry that was cut is dropped, since its value may be cut). Null
     * when no list of fills is in the reply.
     */
    fun parse(reply: String): Parsed? {
        val lenient = ModelJson.extractObjectLenient(reply) { it["fills"] != null || it["fill"] != null || it["results"] != null }
        val list: JsonArray?
        val truncated: Boolean
        if (lenient != null) {
            list = (lenient.obj["fills"] ?: lenient.obj["fill"] ?: lenient.obj["results"]) as? JsonArray
            truncated = lenient.truncated
        } else {
            val text = reply.trim()
            val start = text.indexOf('[')
            if (start < 0) return null
            val wrapped = ModelJson.extractObjectLenient("{\"fills\":" + text.substring(start) + "}") { it["fills"] != null } ?: return null
            list = wrapped.obj["fills"] as? JsonArray
            truncated = wrapped.truncated
        }
        if (list == null) return null
        val entries = if (truncated && list.isNotEmpty()) list.dropLast(1) else list
        val fills = entries.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = scalar(o["targetId"] ?: o["target_id"] ?: o["id"])?.trim().orEmpty()
            val value = scalar(o["value"]).orEmpty().trim()
            if (id.isEmpty() || value.isEmpty()) null else RawFill(id, value, scalar(o["quote"]).orEmpty().trim())
        }
        return Parsed(fills, truncated)
    }

    private fun scalar(e: JsonElement?): String? = when (e) {
        null, is JsonNull -> null
        is JsonPrimitive -> e.content
        else -> ModelJson.text(e)
    }
}

/**
 * The loop every [FormFiller] shares: chunks of targets, one model call each through [call], a lenient read of the reply
 * and, when a reply cannot be read, one retry of that chunk as two smaller lists (a chunk of one target is repeated once).
 * Only an unreadable reply is retried: a refusal, a blocked request or a network error goes straight to the caller.
 * [maxInputChars] is the room for the transcript and field lines in one call.
 */
internal class FormFillRunner(
    private val maxInputChars: Int,
    private val call: suspend (transcript: String, targets: List<FillTarget>) -> String,
) {
    suspend fun run(transcript: String, targets: List<FillTarget>): List<RawFill> {
        if (targets.isEmpty() || transcript.isBlank()) return emptyList()
        val chunks = FormFillWire.chunk(targets, transcript.length, maxInputChars)
        return chunks.flatMap { attempt(transcript, it) }
    }

    private suspend fun attempt(transcript: String, chunk: List<FillTarget>): List<RawFill> {
        readOrNull(transcript, chunk)?.let { return it }
        if (chunk.size == 1) return readOrNull(transcript, chunk) ?: throw AiException.InvalidOutput("The model's answer could not be read")
        val half = chunk.size / 2
        return listOf(chunk.subList(0, half), chunk.subList(half, chunk.size)).flatMap { part ->
            readOrNull(transcript, part) ?: throw AiException.InvalidOutput("The model's answer could not be read")
        }
    }

    private suspend fun readOrNull(transcript: String, chunk: List<FillTarget>): List<RawFill>? {
        val reply = try {
            call(transcript, chunk)
        } catch (e: CancellationException) {
            throw e
        } catch (_: AiException.InvalidOutput) {
            return null
        }
        return FormFillWire.parse(reply)?.fills
    }
}

/** Where voice filling stands before it starts. Pure, so the flow can decide what to show without calling anything. */
sealed interface FormFillingReadiness {
    /** Runs on the device with an installed model. */
    data object ReadyOnDevice : FormFillingReadiness

    /** Runs in the cloud with [provider], by the user's choice. Only the transcript and the labels are sent. */
    data class ReadyCloud(val provider: Provider) : FormFillingReadiness

    /** Nothing was chosen and no model is installed: ask the user to install one or to pick a provider. Nothing is sent. */
    data object NeedsChoice : FormFillingReadiness

    /** On-device was chosen and no model is installed: offer to install one. */
    data object ModelMissing : FormFillingReadiness

    /** The cloud was chosen while "Privacy: on-device only" is on. */
    data object PrivacyBlocked : FormFillingReadiness

    /** The cloud was chosen and [provider] has no key. */
    data class MissingKey(val provider: Provider) : FormFillingReadiness
}

object FormFillingPolicy {
    /**
     * [chosen] is whether the user ever picked a mode for this step. With no choice the default is the device when a
     * model is installed, and a question otherwise: the cloud is never used without a choice.
     */
    fun readiness(config: AiConfig, chosen: Boolean, onDeviceInstalled: Boolean, hasKey: (Provider) -> Boolean): FormFillingReadiness {
        val capability = Capability.FORM_FILLING
        if (config.mode(capability) == ProcessingMode.ON_DEVICE) {
            return when {
                onDeviceInstalled -> FormFillingReadiness.ReadyOnDevice
                chosen -> FormFillingReadiness.ModelMissing
                else -> FormFillingReadiness.NeedsChoice
            }
        }
        if (config.onDeviceOnly) return FormFillingReadiness.PrivacyBlocked
        val provider = config.provider(capability)
        return if (hasKey(provider)) FormFillingReadiness.ReadyCloud(provider) else FormFillingReadiness.MissingKey(provider)
    }
}
