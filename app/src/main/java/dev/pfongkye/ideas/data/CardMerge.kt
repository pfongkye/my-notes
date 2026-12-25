package dev.pfongkye.ideas.data

import java.time.Instant
import java.time.ZoneId

/** A card as the merge reads it: its row, tag names, questions and the captures it was made from. */
data class MergeSide(
    val card: CardEntity,
    val tags: List<String>,
    val questions: List<QuestionEntity>,
    val captureIds: List<String>,
    val tasks: List<CardTaskEntity> = emptyList(),
)

class MergedQuestion(val text: String, val resolved: Boolean) {
    override fun equals(other: Any?) = other is MergedQuestion && other.text == text && other.resolved == resolved

    override fun hashCode() = 31 * text.hashCode() + resolved.hashCode()
}

/**
 * Everything a merge does, worked out before anything is written. The confirmation dialog shows these values and
 * [CardDao.applyMerge] writes them, so what the user reads is what happens. The card [keptId] is the one on screen:
 * it keeps its id, its status and its creation time. The card [absorbedId] is removed.
 */
data class MergePlan(
    val keptId: String,
    val absorbedId: String,
    val title: String,
    val summary: String,
    val bodyMd: String,
    val userEditedFields: String,
    val tags: List<String>,
    val questions: List<MergedQuestion>,
    val movedCaptureIds: List<String>,
    val addedTags: List<String>,
    val addedQuestions: Int,
    /** The kept card had no title (or summary), so the other card's is used. */
    val titleFromAbsorbed: Boolean,
    val summaryFromAbsorbed: Boolean,
    /** Title of the card that is removed. It stays in the body as a heading. */
    val absorbedTitle: String,
    val keptDate: String,
    val absorbedDate: String,
    /** The other card's summary was different and is kept in its section of the body, not dropped. */
    val absorbedSummaryInBody: Boolean,
)

/** Pure functions of merge and split: no Android, no database. */
object CardMerge {
    /** Separator between the sections of a merged body. A Markdown rule, so it reads as a line in plain text too. */
    const val SEPARATOR = "---"

    private val FIELD_ORDER = listOf(
        CardField.TITLE, CardField.SUMMARY, CardField.BODY, CardField.TAGS, CardField.QUESTIONS, CardField.TASKS, CardField.KIND,
    )

    /** Date of a source in a section heading: ISO, so it does not depend on the language of the phone. */
    fun dateOf(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toString()

    fun plan(kept: MergeSide, absorbed: MergeSide, zone: ZoneId = ZoneId.systemDefault()): MergePlan {
        val k = kept.card
        val a = absorbed.card
        val title = k.title.ifBlank { a.title }
        val summary = k.summary.ifBlank { a.summary }
        val keptDate = dateOf(k.createdAt, zone)
        val absorbedDate = dateOf(a.createdAt, zone)
        val absorbedSummaryInBody = a.summary.isNotBlank() && a.summary != summary

        val tags = (kept.tags + absorbed.tags).distinct().sorted()
        val seen = HashSet<String>()
        val questions = ArrayList<MergedQuestion>()
        for (q in kept.questions.sortedBy { it.position }) {
            if (seen.add(normalised(q.text))) questions += MergedQuestion(q.text, q.resolved)
        }
        val keptCount = questions.size
        for (q in absorbed.questions.sortedBy { it.position }) {
            if (seen.add(normalised(q.text))) questions += MergedQuestion(q.text, q.resolved)
        }

        val body = listOf(
            section(k.title, keptDate, null, k.bodyMd),
            SEPARATOR,
            section(a.title, absorbedDate, a.summary.takeIf { absorbedSummaryInBody }, a.bodyMd),
        ).joinToString("\n\n")

        val edited = (fields(k.userEditedFields) + fields(a.userEditedFields) + CardField.BODY)
        return MergePlan(
            keptId = k.id,
            absorbedId = a.id,
            title = title,
            summary = summary,
            bodyMd = body,
            userEditedFields = FIELD_ORDER.filter { it in edited }.joinToString(","),
            tags = tags,
            questions = questions,
            movedCaptureIds = absorbed.captureIds.filter { it !in kept.captureIds },
            addedTags = tags.filter { it !in kept.tags },
            addedQuestions = questions.size - keptCount,
            titleFromAbsorbed = k.title.isBlank() && a.title.isNotBlank(),
            summaryFromAbsorbed = k.summary.isBlank() && a.summary.isNotBlank(),
            absorbedTitle = a.title,
            keptDate = keptDate,
            absorbedDate = absorbedDate,
            absorbedSummaryInBody = absorbedSummaryInBody,
        )
    }

    private fun section(title: String, date: String, summary: String?, body: String): String {
        val heading = "## " + listOf(title.trim(), "($date)").filter { it.isNotEmpty() }.joinToString(" ")
        return listOfNotNull(heading, summary?.trim()?.takeIf { it.isNotEmpty() }, body.trim().takeIf { it.isNotEmpty() })
            .joinToString("\n\n")
    }

    private fun normalised(text: String) = text.trim().lowercase()

    private fun fields(value: String) = value.split(',').filter { it.isNotBlank() }.toSet()

    /**
     * Whether capture [captureId] of a card made from [captureIds] can be detached into a card of its own. A card
     * with one capture cannot: it would leave an empty card, and splitting inside the text of one capture is not
     * supported (docs/decisions.md).
     */
    fun checkSplit(captureIds: List<String>, captureId: String): SplitCheck = when {
        captureId !in captureIds -> SplitCheck.NOT_IN_CARD
        captureIds.size < 2 -> SplitCheck.ONLY_CAPTURE
        else -> SplitCheck.OK
    }
}

enum class SplitCheck { OK, ONLY_CAPTURE, NOT_IN_CARD }

/** What the user can do to the link of a pair of cards. */
enum class LinkAction { ACCEPT, DISMISS }

/**
 * The state machine of a RELATED link. A pair with no row, or a SUGGESTED row, can be accepted ("Lier") or dismissed
 * ("Ignorer"). An accepted link can be undone, which dismisses it so the pair is not suggested again. A dismissed pair
 * never comes back: it cannot be accepted, because it is not shown any more. Repeating an action changes nothing.
 */
object LinkRules {
    /** The state after [action], or null when the action is not allowed from [current] (null = no row). */
    fun next(current: LinkState?, action: LinkAction): LinkState? = when (current) {
        null, LinkState.SUGGESTED -> if (action == LinkAction.ACCEPT) LinkState.ACCEPTED else LinkState.DISMISSED
        LinkState.ACCEPTED -> if (action == LinkAction.DISMISS) LinkState.DISMISSED else LinkState.ACCEPTED
        LinkState.DISMISSED -> if (action == LinkAction.DISMISS) LinkState.DISMISSED else null
    }
}

/** Suggestions of related cards from stored vectors. No network: the vectors are already on the phone. */
object RelatedIdeas {
    fun suggest(
        own: FloatArray,
        vectors: Sequence<EmbeddingVector>,
        cardId: String,
        excluded: Set<String>,
        k: Int = SemanticTuning.MAX_RELATED,
        minScore: Float = SemanticTuning.RELATED_MIN_SIMILARITY,
    ): List<ScoredCard> = VectorSearch.topK(
        k, minScore,
        vectors.filter { it.cardId != cardId && it.cardId !in excluded && it.dim == own.size }
            .map { ScoredCard(it.cardId, VectorSearch.dot(own, it.vector)) },
    )
}

/**
 * Everything [CardDao.undoMerge] needs to put both cards back as they were: the rows, tags, questions, captures,
 * vectors and links of both, and the links the merge created. Kept in memory for the undo window only.
 */
class MergeSnapshot(
    val plan: MergePlan,
    val kept: CardEntity,
    val absorbed: CardEntity,
    val keptTagIds: List<Long>,
    val absorbedTagIds: List<Long>,
    val keptQuestions: List<QuestionEntity>,
    val absorbedQuestions: List<QuestionEntity>,
    val keptCaptureIds: List<String>,
    val absorbedCaptureIds: List<String>,
    val keptEmbedding: EmbeddingEntity?,
    val absorbedEmbedding: EmbeddingEntity?,
    val absorbedLinks: List<LinkEntity>,
    val createdLinkIds: List<Long>,
    /** `updatedAt` the kept card got from the merge. If it changed, the user edited the card and undo is refused. */
    val mergedUpdatedAt: Long,
    /** Checklist items of the absorbed card, as they were, so undo can move them back. */
    val absorbedTasks: List<CardTaskEntity> = emptyList(),
)

/** Vector of a merged card before it is embedded again: the mean of both, normalised. Null when they cannot be combined. */
internal fun mergedVector(a: EmbeddingEntity?, b: EmbeddingEntity?): ByteArray? {
    if (a == null || b == null || a.dim == 0 || a.dim != b.dim || a.modelId != b.modelId) return null
    val x = dev.pfongkye.ideas.embedding.VectorCodec.decode(a.vector)
    val y = dev.pfongkye.ideas.embedding.VectorCodec.decode(b.vector)
    if (x.size != y.size) return null
    return dev.pfongkye.ideas.embedding.VectorCodec.encode(FloatArray(x.size) { x[it] + y[it] })
}

/** Marker in `text_hash` of a vector made by a merge. It matches no real hash, so the next embedding run replaces it. */
const val MERGED_VECTOR_HASH = "merged"
