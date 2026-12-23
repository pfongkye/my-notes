package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.TokenBudget

/** The text of one card offered to the answering step. [text] is already cut to what may be sent. */
data class AnswerSource(val id: String, val title: String, val text: String)

/**
 * The answering step (Ask my ideas). Takes a [system] prompt and the [user] message and returns the raw reply. One
 * implementation per provider and one on the device. A cloud one goes through [CloudGateway], so N4 holds: no request is
 * made while the step is set to the device, while "Privacy: on-device only" is on, or without a key. The on-device one
 * throws [AiException.ModelNotInstalled] when no model is installed and never falls back to the cloud.
 */
interface Answerer {
    suspend fun answer(system: String, user: String): String
}

/** What to send for one question. Built before anything is sent, so the user can be shown it first. */
data class AnswerRequest(val question: String, val notes: List<AnswerSource>, val user: String)

/** What the reply of the model means for the user. */
sealed interface AnswerOutcome {
    /** [text] has the citations replaced by `[1]`, `[2]`... in the order of [cited]. [cited] has only known ids. */
    data class Answer(val text: String, val cited: List<String>) : AnswerOutcome

    /** The cards do not contain the answer (the model said so, or said nothing). The app shows its own text. */
    data object Refusal : AnswerOutcome
}

/** How many cards and characters one question may use, and where they come from. Pure. */
data class AnswerLimits(val maxCards: Int, val maxChars: Int) {
    companion object {
        /** On the device: the top 5 cards inside the token budget of the prompt, the question and the reply. */
        fun onDevice(systemChars: Int, question: String): AnswerLimits =
            AnswerLimits(
                ON_DEVICE_CARDS,
                TokenBudget.maxInputChars(systemChars + AnswerPrompt.clipQuestion(question).length + AnswerPrompt.FRAME_CHARS),
            )

        /** In the cloud: more cards, and a generous but bounded text, never the library. */
        val cloud = AnswerLimits(CLOUD_CARDS, CLOUD_CHARS)

        const val ON_DEVICE_CARDS = 5
        const val CLOUD_CARDS = 12
        const val CLOUD_CHARS = 60_000
    }
}

/** The user message of the answering step and the reading of the reply. Pure, so it is tested without a model. */
object AnswerPrompt {
    const val NO_ANSWER = "NO_ANSWER"
    const val MAX_QUESTION_CHARS = 1_000

    /** Characters of the headings of the user message beside the notes and the question. */
    const val FRAME_CHARS = 60

    private const val CUT = "..."
    private const val MIN_CARD_CHARS = 80

    fun clipQuestion(question: String): String = question.trim().let { if (it.length <= MAX_QUESTION_CHARS) it else it.substring(0, MAX_QUESTION_CHARS) }

    /**
     * The first [AnswerLimits.maxCards] of [candidates] (best first), cut so that all the notes together stay inside
     * [AnswerLimits.maxChars]. The room is shared fairly: a short card keeps all its text and what it does not use goes to
     * the cards after it. A card that is cut ends with "...". A card with no room left is left out.
     */
    fun build(question: String, candidates: List<AnswerSource>, limits: AnswerLimits): AnswerRequest {
        val q = clipQuestion(question)
        val picked = candidates.distinctBy { it.id }.filter { it.text.isNotBlank() || it.title.isNotBlank() }.take(limits.maxCards)
        var room = limits.maxChars
        val notes = ArrayList<AnswerSource>(picked.size)
        picked.forEachIndexed { index, card ->
            val share = room / (picked.size - index)
            val head = heading(card).length
            val allowed = share - head
            if (allowed < MIN_CARD_CHARS && card.text.length > allowed) return@forEachIndexed
            val text = if (card.text.length <= allowed) card.text else card.text.substring(0, (allowed - CUT.length).coerceAtLeast(0)).trimEnd() + CUT
            room -= head + text.length
            notes += card.copy(text = text)
        }
        return AnswerRequest(q, notes, userMessage(q, notes))
    }

    private fun heading(card: AnswerSource) = "### NOTE ${card.id}: ${card.title.replace('\n', ' ').trim()}\n\n"

    private fun userMessage(question: String, notes: List<AnswerSource>): String = buildString {
        append("## NOTES\n\n")
        notes.forEach { append(heading(it)).append(it.text.trim()).append("\n\n") }
        append("## QUESTION\n").append(question)
    }

    private val marker = Regex("""\[([^\[\]\n]{1,200})]""")
    private val separators = Regex("""\s*[,;]\s*""")

    /**
     * Reads the reply. A reply that starts with [NO_ANSWER], or is empty, is a [AnswerOutcome.Refusal]. Otherwise every
     * `[id]` (or `[id1, id2]`) is checked against [known]: an unknown id is dropped, a known one becomes `[n]` where n is
     * its place in the list of cited cards. Ids the model made up never reach the user.
     */
    fun parse(reply: String, known: Set<String>): AnswerOutcome {
        val text = reply.trim()
        if (text.isEmpty() || text.trimStart('"', '\'', '*', '`', ' ', '[', '(').startsWith(NO_ANSWER, ignoreCase = true)) return AnswerOutcome.Refusal
        val cited = ArrayList<String>()
        val replaced = marker.replace(text) { m ->
            val ids = m.groupValues[1].split(separators).map { it.trim().removePrefix("id=").removePrefix("id:").removePrefix("NOTE ").trim() }
            val valid = ids.filter { it in known }
            if (valid.isEmpty()) return@replace ""
            valid.joinToString("") { id ->
                if (id !in cited) cited += id
                "[${cited.indexOf(id) + 1}]"
            }
        }
        val clean = replaced.replace(Regex("""[ \t]+"""), " ").replace(Regex(""" +([.,;:!?])"""), "$1").replace(Regex(""" +\n"""), "\n").trim()
        if (clean.isEmpty()) return AnswerOutcome.Refusal
        return AnswerOutcome.Answer(clean, cited)
    }
}

/** Whether a question may run now, and what the user must be told or asked first. Pure. */
enum class AskProblem {
    /** On-device is the default but no model is installed and the user never chose: they must choose. */
    NEEDS_CHOICE,

    /** The step is set to the device and no model is installed. */
    MODEL_MISSING,

    /** The step is set to the cloud and "Privacy: on-device only" is on. */
    BLOCKED_BY_PRIVACY,

    /** The step is set to the cloud and the provider has no key. */
    MISSING_KEY,
}

/** The decision for one question. [problem] set means nothing runs and nothing is sent. */
data class AskPlan(
    val cloud: Boolean,
    val problem: AskProblem?,
    /** True in the cloud until the user saw what is sent for this provider and model. */
    val needsConfirmation: Boolean,
    val provider: Provider,
    val model: String,
) {
    companion object {
        fun of(config: AiConfig, chosen: Boolean, confirmed: String?, onDeviceInstalled: Boolean, hasKey: (Provider) -> Boolean): AskPlan {
            val provider = config.provider(Capability.ANSWERING)
            val model = config.model(Capability.ANSWERING, provider)
            if (config.mode(Capability.ANSWERING) == ProcessingMode.ON_DEVICE) {
                val problem = when {
                    onDeviceInstalled -> null
                    !chosen -> AskProblem.NEEDS_CHOICE
                    else -> AskProblem.MODEL_MISSING
                }
                return AskPlan(false, problem, false, provider, model)
            }
            val problem = when {
                config.onDeviceOnly -> AskProblem.BLOCKED_BY_PRIVACY
                !hasKey(provider) -> AskProblem.MISSING_KEY
                else -> null
            }
            return AskPlan(true, problem, !AnsweringConsent.isConfirmed(config, confirmed), provider, model)
        }
    }
}

/** The cloud provider and model for which the user saw what is sent. Changing either asks again. */
object AnsweringConsent {
    fun signature(config: AiConfig): String {
        val provider = config.provider(Capability.ANSWERING)
        return "CLOUD|${provider.name}|${config.model(Capability.ANSWERING, provider)}"
    }

    fun isConfirmed(config: AiConfig, confirmedSignature: String?): Boolean =
        config.mode(Capability.ANSWERING) == ProcessingMode.CLOUD && confirmedSignature != null && confirmedSignature == signature(config)
}
