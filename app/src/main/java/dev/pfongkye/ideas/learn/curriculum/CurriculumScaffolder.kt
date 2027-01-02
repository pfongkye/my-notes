package dev.pfongkye.ideas.learn.curriculum

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnStep
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Sends one prompt to the model chosen by [decision] (the device or a cloud provider) and returns the raw reply. */
fun interface CurriculumTextModel {
    /** [decision] is [LearnAiDecision.UseDevice] or [LearnAiDecision.UseCloud], never a refusal. */
    suspend fun complete(decision: LearnAiDecision, system: String, user: String): String
}

/**
 * What to propose a tree from. [documentText] is text already extracted from a document that a parent, tutor or school
 * provided. [strictToDocument] tells the model to add no topic the document does not contain.
 */
data class ScaffoldRequest(
    val documentText: String,
    val level: String,
    val subject: String,
    val language: String,
    val strictToDocument: Boolean = true,
    val country: String = CurriculumDraft.UNKNOWN_COUNTRY,
)

/** The answer of [CurriculumScaffolder.propose]. Nothing in it creates a tree: the user reviews a [Draft] first. */
sealed interface ScaffoldResult {
    /** [truncated] is true when the document was cut to fit the model. [attempts] is 1 or 2. */
    data class Draft(val draft: CurriculumDraft, val truncated: Boolean, val attempts: Int) : ScaffoldResult

    /** The privacy value, a missing key or model, or a switched-off step refused the call. Nothing was sent. */
    data class Blocked(val reason: LearnBlock) : ScaffoldResult

    /** The first cloud use of this provider was not confirmed yet. Nothing was sent. */
    data class NeedsFirstUse(val decision: LearnAiDecision.NeedsFirstUse) : ScaffoldResult

    /** The reply was invalid twice. [errors] are the problems of the last reply. */
    data class Invalid(val errors: List<String>) : ScaffoldResult

    /** The model call failed (network, key, no on-device model). */
    data class ModelError(val message: String) : ScaffoldResult

    /** The document text is empty. Nothing was sent. */
    data object EmptyDocument : ScaffoldResult
}

/**
 * Proposes a curriculum tree from the text of a document (R43, R52.3). The call goes through [LearnAiGate] for the step
 * "Tree scaffolding", so the privacy value of the module applies and nothing leaves the phone when it says no.
 * The prompt holds the document text, the level, the subject and the language, and nothing from any profile.
 * An invalid reply is retried once with the list of problems. The result is a [CurriculumDraft], not a created tree.
 */
class CurriculumScaffolder(
    private val gate: LearnAiGate,
    private val model: CurriculumTextModel,
    private val prompts: PromptLoader,
) {
    suspend fun propose(profileId: String, request: ScaffoldRequest): ScaffoldResult {
        val document = request.documentText.trim()
        if (document.isEmpty()) return ScaffoldResult.EmptyDocument
        val decision = gate.decide(profileId, LearnStep.TREE_SCAFFOLDING)
        when (decision) {
            is LearnAiDecision.Blocked -> return ScaffoldResult.Blocked(decision.reason)
            is LearnAiDecision.NeedsFirstUse -> return ScaffoldResult.NeedsFirstUse(decision)
            LearnAiDecision.UseDevice, is LearnAiDecision.UseCloud -> Unit
        }
        val limit = if (decision is LearnAiDecision.UseDevice) MAX_CHARS_ON_DEVICE else MAX_CHARS_CLOUD
        val truncated = document.length > limit
        val text = if (truncated) document.substring(0, limit) else document
        val system = systemPrompt(request)
        val user = userMessage(text)
        var lastErrors = emptyList<String>()
        for (attempt in 1..MAX_ATTEMPTS) {
            val message = if (attempt == 1) user else user + retryNote(lastErrors)
            val reply = try {
                model.complete(decision, system, message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AiException) {
                return ScaffoldResult.ModelError(e.message ?: e.javaClass.simpleName)
            } catch (e: Exception) {
                return ScaffoldResult.ModelError(e.message ?: e.javaClass.simpleName)
            }
            val parsed = parse(reply, request)
            if (parsed.draft != null) return ScaffoldResult.Draft(parsed.draft, truncated, attempt)
            lastErrors = parsed.errors
        }
        return ScaffoldResult.Invalid(lastErrors)
    }

    private fun systemPrompt(r: ScaffoldRequest): String {
        val scope = if (r.strictToDocument) STRICT_RULE else OPEN_RULE
        return prompts.load(PROMPT).render(
            mapOf("level" to r.level.trim(), "subject" to r.subject.trim(), "language" to languageName(r.language), "scope" to scope),
        )
    }

    private fun userMessage(text: String) = "<document>\n$text\n</document>"

    private fun retryNote(errors: List<String>) =
        "\n\nYour previous reply was not valid:\n" + errors.take(MAX_ERRORS_IN_RETRY).joinToString("\n") { "- $it" } +
            "\nReply again with one corrected JSON object and nothing else."

    private class Parsed(val draft: CurriculumDraft? = null, val errors: List<String> = emptyList())

    private fun parse(reply: String, r: ScaffoldRequest): Parsed {
        val obj = extractObject(reply) ?: return Parsed(errors = listOf("The reply is not a JSON object"))
        val subjectsIn = (obj["subjects"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val skillsIn = (obj["skills"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (skillsIn.isEmpty()) return Parsed(errors = listOf("The reply has no skills"))
        if (skillsIn.size > MAX_SKILLS) return Parsed(errors = listOf("The reply has ${skillsIn.size} skills, at most $MAX_SKILLS are allowed"))
        fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val lang = r.language
        val levelId = CurriculumDraft.slug(r.level, "level")
        val subjects = subjectsIn.ifEmpty { listOf(buildJsonObject { put("id", "main"); put("title", r.subject.trim().ifEmpty { "Subject" }) }) }
        val packJson = buildJsonObject {
            put("meta", buildJsonObject {
                put("note", "Proposed by the AI from a document given by the user or tutor. Reviewed and approved by the user.")
                put("source", "user-document")
                put("attribution", "user")
                put("reviewStatus", "needs-human-review")
            })
            put("id", "draft-${CurriculumDraft.slug(r.subject, "subject")}-$levelId")
            put("schemaVersion", CurriculumPackLoader.SUPPORTED_SCHEMA_VERSION)
            put("country", r.country.ifBlank { CurriculumDraft.UNKNOWN_COUNTRY })
            put("language", lang)
            put("name", buildJsonObject { put(lang, r.subject.trim().ifEmpty { "Curriculum" } + " " + r.level.trim()) })
            put("levels", JsonArray(listOf(buildJsonObject { put("id", levelId); put("label", r.level.trim().ifEmpty { "Level" }); put("order", 1) })))
            put("subjects", JsonArray(subjects.map { s ->
                buildJsonObject {
                    put("id", str(s, "id").orEmpty())
                    put("title", buildJsonObject { put(lang, str(s, "title").orEmpty()) })
                }
            }))
            put("skills", JsonArray(skillsIn.map { s ->
                val parent = str(s, "parent")
                buildJsonObject {
                    put("id", str(s, "id").orEmpty())
                    put("subject", str(s, "subject") ?: str(subjects.first(), "id").orEmpty())
                    if (parent != null) put("parent", parent)
                    put("level", levelId)
                    put("title", buildJsonObject { put(lang, str(s, "title").orEmpty()) })
                    put("prerequisites", JsonArray((s["prerequisites"] as? JsonArray).orEmpty().mapNotNull { e -> (e as? JsonPrimitive)?.contentOrNull?.let { JsonPrimitive(it) } }))
                    put("difficulty", JsonArray((s["difficulty"] as? JsonArray).orEmpty().mapNotNull { e -> (e as? JsonPrimitive)?.contentOrNull?.let { JsonPrimitive(it) } }))
                }
            }))
        }
        return try {
            val pack = CurriculumPackLoader.parse(Json.encodeToString(JsonObject.serializer(), packJson))
            Parsed(draft = CurriculumDraft.fromPack(pack))
        } catch (e: CurriculumPackException) {
            Parsed(errors = e.errors)
        }
    }

    /** Finds the JSON object in a reply that may have a markdown fence or a sentence around it. */
    private fun extractObject(reply: String): JsonObject? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            Json.parseToJsonElement(reply.substring(start, end + 1)) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    }

    private fun languageName(code: String) = when (code) {
        "fr" -> "French"
        "en" -> "English"
        else -> code
    }

    companion object {
        const val PROMPT = "learn-curriculum-scaffold.v1"
        const val MAX_ATTEMPTS = 2
        const val MAX_SKILLS = 150
        const val MAX_CHARS_CLOUD = 60_000
        const val MAX_CHARS_ON_DEVICE = 12_000
        private const val MAX_ERRORS_IN_RETRY = 10
        const val STRICT_RULE =
            "Use only topics that appear in the document. Do not add a topic, a prerequisite or a link from your own knowledge. " +
                "If the document is short, return a short tree."
        const val OPEN_RULE =
            "Base the tree on the document. You may add a missing prerequisite that the document clearly assumes."
    }
}

private fun JsonArray?.orEmpty(): List<kotlinx.serialization.json.JsonElement> = this?.toList() ?: emptyList()
