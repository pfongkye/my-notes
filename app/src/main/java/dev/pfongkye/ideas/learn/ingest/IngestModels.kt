package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.learn.curriculum.Difficulty

/** Where a source came from. */
enum class SourceType { PDF, IMAGE, TEXT, URL }

/** How far a source got. [ERROR] keeps the message and shows a retry button (R39.4). */
enum class SourceStatus {
    /** Text extracted and split, the preview is shown, no card exists yet. */
    PREVIEW,

    /** Cards are being generated. */
    GENERATING,

    /** Cards were generated and wait in the review screen or were reviewed. */
    READY,

    /** Reading or generation failed. No card was created. */
    ERROR,
}

/** The counts the review screen shows next to the generated cards. */
data class GenerationStats(
    /** Cards whose citation was not found in the source text. */
    val droppedNoCitation: Int = 0,
    /** Cards that repeat an existing prompt. */
    val droppedDuplicate: Int = 0,
    /** Cards with an unusable shape (no blank in a cloze, too few distractors, a code sample from MDN). */
    val droppedInvalid: Int = 0,
) {
    val dropped: Int get() = droppedNoCitation + droppedDuplicate + droppedInvalid

    operator fun plus(other: GenerationStats) = GenerationStats(
        droppedNoCitation + other.droppedNoCitation,
        droppedDuplicate + other.droppedDuplicate,
        droppedInvalid + other.droppedInvalid,
    )
}

/**
 * One imported source. The licence fields follow docs/learn.md section 12 and R40.1.
 * [uri] is the URL for a web page and the display name of a file otherwise.
 */
data class Source(
    val id: String,
    val profileId: String,
    val type: SourceType,
    val title: String,
    val uri: String,
    val license: SourceLicense,
    val language: String?,
    val status: SourceStatus,
    val error: String? = null,
    val stats: GenerationStats = GenerationStats(),
    val createdAt: Long = 0L,
)

enum class DraftStatus {
    /** Generated and not reviewed. Never enters a session. */
    PENDING,
    ACCEPTED,
    REJECTED,
}

enum class DraftType(val key: String) {
    CLOZE("cloze"),
    SHORT_ANSWER("short_answer"),
    MULTIPLE_CHOICE("multiple_choice"),
    SCENARIO("scenario"),
    ;

    companion object {
        fun fromKey(key: String?): DraftType? = entries.firstOrNull { it.key == key?.trim()?.lowercase() }
    }
}

/** Where a card's fact comes from: a passage of the source and a span quoted from it (R38.6). */
data class Citation(val passageId: String, val quote: String)

/**
 * A card generated from a source. [choices] holds the correct answer and the distractors for a multiple choice card, in
 * a fixed order (the session shuffles). Only [DraftStatus.ACCEPTED] cards may enter a session, see [SessionEligibility].
 */
data class DraftCard(
    val id: String,
    val profileId: String,
    val sourceId: String,
    val type: DraftType,
    val level: Difficulty,
    val prompt: String,
    val answer: String,
    val choices: List<String> = emptyList(),
    val explanation: String = "",
    val citation: Citation,
    val status: DraftStatus = DraftStatus.PENDING,
    val createdAt: Long = 0L,
)

/** The rule "pending cards stay out of sessions" (R39.1). The session builder of step 2 calls this. */
object SessionEligibility {
    fun eligible(card: DraftCard): Boolean = card.status == DraftStatus.ACCEPTED

    fun eligible(cards: List<DraftCard>): List<DraftCard> = cards.filter(::eligible)
}

/**
 * Persistence of generated cards. The integration step maps it to the `card` table (status, citation columns).
 * Every method is scoped by profile.
 */
interface DraftCardStore {
    suspend fun insertAll(cards: List<DraftCard>)

    suspend fun bySource(profileId: String, sourceId: String): List<DraftCard>

    suspend fun pending(profileId: String): List<DraftCard>

    suspend fun update(card: DraftCard)

    suspend fun setStatus(profileId: String, ids: Collection<String>, status: DraftStatus)

    /** The prompts of every card of the profile, whatever its status, for de-duplication. Includes cards of the review sessions. */
    suspend fun knownPrompts(profileId: String): List<String>

    suspend fun deleteBySource(profileId: String, sourceId: String)
}

/** Persistence of sources and their passages. The integration step maps it to the `source` table. */
interface SourceStore {
    suspend fun put(source: Source)

    suspend fun get(profileId: String, id: String): Source?

    suspend fun list(profileId: String): List<Source>

    /** The split text of a source, kept on the phone so that citations can be shown and checked again. */
    suspend fun putPassages(sourceId: String, passages: List<Passage>)

    suspend fun passages(sourceId: String): List<Passage>

    suspend fun delete(profileId: String, id: String)
}

/** In-memory stores for tests and for the app until the tables exist. Nothing survives a restart. */
class InMemoryDraftCardStore : DraftCardStore {
    private val cards = LinkedHashMap<String, DraftCard>()

    override suspend fun insertAll(cards: List<DraftCard>) {
        cards.forEach { this.cards[it.id] = it }
    }

    override suspend fun bySource(profileId: String, sourceId: String) =
        cards.values.filter { it.profileId == profileId && it.sourceId == sourceId }

    override suspend fun pending(profileId: String) =
        cards.values.filter { it.profileId == profileId && it.status == DraftStatus.PENDING }

    override suspend fun update(card: DraftCard) {
        if (cards.containsKey(card.id)) cards[card.id] = card
    }

    override suspend fun setStatus(profileId: String, ids: Collection<String>, status: DraftStatus) {
        ids.forEach { id -> cards[id]?.takeIf { it.profileId == profileId }?.let { cards[id] = it.copy(status = status) } }
    }

    override suspend fun knownPrompts(profileId: String) = cards.values.filter { it.profileId == profileId }.map { it.prompt }

    override suspend fun deleteBySource(profileId: String, sourceId: String) {
        cards.values.removeAll { it.profileId == profileId && it.sourceId == sourceId }
    }
}

class InMemorySourceStore : SourceStore {
    private val sources = LinkedHashMap<String, Source>()
    private val passages = HashMap<String, List<Passage>>()

    override suspend fun put(source: Source) {
        sources[source.id] = source
    }

    override suspend fun get(profileId: String, id: String) = sources[id]?.takeIf { it.profileId == profileId }

    override suspend fun list(profileId: String) = sources.values.filter { it.profileId == profileId }

    override suspend fun putPassages(sourceId: String, passages: List<Passage>) {
        this.passages[sourceId] = passages
    }

    override suspend fun passages(sourceId: String) = passages[sourceId].orEmpty()

    override suspend fun delete(profileId: String, id: String) {
        if (sources[id]?.profileId == profileId) {
            sources.remove(id)
            passages.remove(id)
        }
    }
}
