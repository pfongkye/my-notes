package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.ModelJson
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Names of the prompt files of the ingestion pipeline. Each new prompt gets a new version, old files stay. */
object IngestPrompts {
    const val CARDS = "learn-cards.v1"
    const val CARDS_REPAIR = "learn-cards-repair.v1"
    const val SUMMARY = "learn-summary.v1"
}

/** What one generation run produced. [cards] are pending. */
data class GenerationResult(val cards: List<DraftCard>, val stats: GenerationStats)

/** The generation failed and created no card (R39.4). */
class GenerationFailed(message: String, val retryable: Boolean, cause: Throwable? = null) : Exception(message, cause)

/** A card as the model wrote it, before any check. */
data class RawCard(
    val type: DraftType?,
    val level: Difficulty?,
    val prompt: String,
    val answer: String,
    val distractors: List<String>,
    val explanation: String,
    val passage: String,
    val quote: String,
)

/**
 * Asks the model for cards, reads the strict JSON, checks every citation against the source text and drops what does not
 * pass. Nothing here reaches a provider by itself: [model] is built by the caller after `LearnAiGate` allowed the step.
 */
class CardGenerator(
    private val model: Answerer,
    private val prompts: PromptLoader,
    private val newId: () -> String,
    private val now: () -> Long,
) {
    /**
     * @param passages the split source text
     * @param known normalised prompts of existing cards (see [TextMatch.promptKey]). New cards that match are dropped.
     * @param forbidCode true for a source whose code samples may not be copied (MDN, R40.4)
     * @throws GenerationFailed when a batch has no valid JSON after the repair attempt, or the provider failed. No card is returned then.
     */
    suspend fun generate(
        profileId: String,
        sourceId: String,
        passages: List<Passage>,
        language: String,
        learnerLevel: String,
        known: Set<String>,
        forbidCode: Boolean,
        maxCardsPerBatch: Int = DEFAULT_CARDS_PER_BATCH,
    ): GenerationResult {
        val byId = passages.associateBy { it.id }
        val seen = HashSet(known)
        val cards = mutableListOf<DraftCard>()
        var stats = GenerationStats()
        for (batch in batches(passages)) {
            val raw = askBatch(batch, language, learnerLevel, maxCardsPerBatch)
            for (card in raw) {
                val verdict = check(card, byId, forbidCode, seen)
                when (verdict) {
                    is Verdict.Keep -> {
                        seen += TextMatch.promptKey(card.prompt)
                        cards += verdict.toDraft(profileId, sourceId, newId(), now())
                    }
                    Verdict.NoCitation -> stats += GenerationStats(droppedNoCitation = 1)
                    Verdict.Duplicate -> stats += GenerationStats(droppedDuplicate = 1)
                    Verdict.Invalid -> stats += GenerationStats(droppedInvalid = 1)
                }
            }
        }
        return GenerationResult(cards, stats)
    }

    private suspend fun askBatch(batch: List<Passage>, language: String, learnerLevel: String, maxCards: Int): List<RawCard> {
        val prompt = prompts.load(IngestPrompts.CARDS)
        val system = prompt.render(mapOf("language" to language, "level" to learnerLevel.ifBlank { "unspecified" }, "max_cards" to maxCards.toString()))
        val user = formatPassages(batch)
        val first = complete(system, user)
        parseCards(first)?.let { return it }
        // One repair: the reply is sent back with what was wrong. A second failure ends the run.
        val repairPrompt = prompts.load(IngestPrompts.CARDS_REPAIR).render(mapOf("reply" to first.take(MAX_REPAIR_ECHO_CHARS)))
        val second = complete(system, repairPrompt + "\n\n" + user)
        return parseCards(second) ?: throw GenerationFailed("The model did not return valid JSON cards", retryable = true)
    }

    private suspend fun complete(system: String, user: String): String = try {
        model.answer(system, user)
    } catch (e: AiException) {
        throw GenerationFailed(e.message ?: "The model call failed", e.retryable, e)
    }

    private sealed interface Verdict {
        data class Keep(val card: RawCard, val type: DraftType, val level: Difficulty, val passage: Passage) : Verdict {
            fun toDraft(profileId: String, sourceId: String, id: String, createdAt: Long): DraftCard {
                val choices = if (type == DraftType.MULTIPLE_CHOICE) listOf(card.answer.trim()) + card.distractors.map { it.trim() } else emptyList()
                return DraftCard(
                    id = id,
                    profileId = profileId,
                    sourceId = sourceId,
                    type = type,
                    level = level,
                    prompt = card.prompt.trim(),
                    answer = card.answer.trim(),
                    choices = choices,
                    explanation = card.explanation.trim(),
                    citation = Citation(passage.id, card.quote.trim()),
                    createdAt = createdAt,
                )
            }
        }

        data object NoCitation : Verdict
        data object Duplicate : Verdict
        data object Invalid : Verdict
    }

    private fun check(card: RawCard, byId: Map<String, Passage>, forbidCode: Boolean, seen: Set<String>): Verdict {
        val type = card.type ?: return Verdict.Invalid
        if (card.prompt.isBlank() || card.answer.isBlank()) return Verdict.Invalid
        if (type == DraftType.CLOZE && !card.prompt.contains(CLOZE_BLANK)) return Verdict.Invalid
        if (type == DraftType.MULTIPLE_CHOICE) {
            val options = card.distractors.map { TextMatch.promptKey(it) }.filter { it.isNotEmpty() }.distinct()
            if (options.size < 2 || TextMatch.promptKey(card.answer) in options) return Verdict.Invalid
        }
        if (forbidCode && looksLikeCode(card)) return Verdict.Invalid
        val passage = byId[card.passage.trim().lowercase()] ?: return Verdict.NoCitation
        // A quote too short to prove anything does not count as a citation.
        if (TextMatch.normalize(card.quote).length < MIN_QUOTE_CHARS || !TextMatch.contains(passage.text, card.quote)) return Verdict.NoCitation
        if (TextMatch.promptKey(card.prompt) in seen) return Verdict.Duplicate
        val level = card.level ?: defaultLevel(type)
        return Verdict.Keep(card, type, level, passage)
    }

    companion object {
        const val DEFAULT_CARDS_PER_BATCH = 8
        const val MAX_BATCH_CHARS = 6_000
        const val MIN_QUOTE_CHARS = 12
        const val CLOZE_BLANK = "[...]"
        private const val MAX_REPAIR_ECHO_CHARS = 4_000

        fun defaultLevel(type: DraftType): Difficulty = when (type) {
            DraftType.MULTIPLE_CHOICE -> Difficulty.RECOGNITION
            DraftType.CLOZE, DraftType.SHORT_ANSWER -> Difficulty.RECALL
            DraftType.SCENARIO -> Difficulty.APPLY
        }

        /** Passages in groups of about [MAX_BATCH_CHARS] characters, in order. */
        fun batches(passages: List<Passage>): List<List<Passage>> {
            val out = mutableListOf<MutableList<Passage>>()
            var size = 0
            for (p in passages) {
                if (out.isEmpty() || size + p.text.length > MAX_BATCH_CHARS) {
                    out += mutableListOf<Passage>()
                    size = 0
                }
                out.last() += p
                size += p.text.length
            }
            return out
        }

        /** The user message: each passage under its id and heading. The ids are what the model must cite. */
        fun formatPassages(passages: List<Passage>): String = passages.joinToString("\n\n") { p ->
            buildString {
                append("[").append(p.id.uppercase()).append("]")
                if (p.heading.isNotBlank()) append(" ").append(p.headingPath.joinToString(" > "))
                append("\n").append(p.text)
            }
        }

        fun looksLikeCode(card: RawCard): Boolean {
            val all = listOf(card.prompt, card.answer, card.explanation, card.quote) + card.distractors
            return all.any { it.contains("```") || it.contains("<pre") }
        }

        /** The cards of a reply, or null when the reply is not JSON with a `cards` array. Card by card errors are not fatal. */
        fun parseCards(reply: String): List<RawCard>? {
            val obj: JsonObject = ModelJson.extractObject(reply) ?: return null
            val array = obj["cards"] as? JsonArray ?: return null
            return array.mapNotNull { element ->
                val o = element as? JsonObject ?: return@mapNotNull null
                RawCard(
                    type = DraftType.fromKey(ModelJson.text(o["type"])),
                    level = ModelJson.text(o["level"])?.let { Difficulty.fromKey(it.trim().lowercase()) },
                    prompt = ModelJson.text(o["prompt"]).orEmpty(),
                    answer = ModelJson.text(o["answer"]).orEmpty(),
                    distractors = ModelJson.strings(o["distractors"]),
                    explanation = ModelJson.text(o["explanation"]).orEmpty(),
                    passage = ModelJson.text(o["passage"]).orEmpty(),
                    quote = ModelJson.text(o["quote"]).orEmpty(),
                )
            }
        }
    }
}
