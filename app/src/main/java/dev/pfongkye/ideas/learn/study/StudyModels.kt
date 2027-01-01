package dev.pfongkye.ideas.learn.study

import dev.pfongkye.ideas.learn.data.CardEntity
import dev.pfongkye.ideas.learn.data.ReviewStateEntity
import dev.pfongkye.ideas.learn.data.SkillEntity
import dev.pfongkye.ideas.learn.data.StreakStateEntity
import dev.pfongkye.ideas.learn.engine.CardSnapshot
import dev.pfongkye.ideas.learn.engine.CardStatus
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.engine.SkillSnapshot
import dev.pfongkye.ideas.learn.engine.StreakState
import dev.pfongkye.ideas.learn.srs.CardPhase
import dev.pfongkye.ideas.learn.srs.MemoryState
import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate

/** The four card types of R30 and learn.md section 7. */
enum class CardType { CLOZE, SHORT, MULTIPLE_CHOICE, SCENARIO }

/** Stored status of a card. Only [ACCEPTED] cards are scheduled. */
enum class CardReviewStatus { PENDING, ACCEPTED, REJECTED }

/** A skill with what the screens show. [cardCount] counts accepted cards. */
data class Skill(
    val id: Long,
    val profileId: String,
    val parentId: Long?,
    val title: String,
    val language: String,
    val prerequisites: List<Long>,
    val level: Int,
    val mastered: Boolean,
    val unlocked: Boolean,
    val cardCount: Int = 0,
)

data class Card(
    val id: Long,
    val profileId: String,
    val skillId: Long,
    val sourceId: Long?,
    val type: CardType,
    val level: DifficultyLevel,
    val prompt: String,
    val answer: String,
    val options: List<String>,
    val citation: String,
    val status: CardReviewStatus,
    val translationOf: Long?,
    val language: String,
    val flagged: Boolean,
    val createdAt: Long,
)

internal inline fun <reified E : Enum<E>> enumOr(name: String, fallback: E): E = enumValues<E>().firstOrNull { it.name == name } ?: fallback

internal fun encodeOptions(options: List<String>): String = JSONArray(options).toString()

internal fun decodeOptions(json: String): List<String> = try {
    val a = JSONArray(json)
    List(a.length()) { a.getString(it) }
} catch (_: Exception) {
    emptyList()
}

internal fun SkillEntity.toModel(cardCount: Int = 0) = Skill(
    id, profileId, parentId, title, language,
    prerequisites.split(',').mapNotNull { it.trim().toLongOrNull() },
    level, mastered, unlocked, cardCount,
)

internal fun CardEntity.toModel() = Card(
    id, profileId, skillId, sourceId,
    enumOr(type, CardType.SHORT), enumOr(level, DifficultyLevel.Recall), prompt, answer, decodeOptions(options), citation,
    enumOr(status, CardReviewStatus.PENDING), translationOf, language, flagged, createdAt,
)

internal fun ReviewStateEntity.toMemory() = MemoryState(
    phase = enumOr(phase, CardPhase.Learning),
    step = step,
    stability = stability,
    difficulty = difficulty,
    dueAt = Instant.ofEpochMilli(due),
    lapses = lapses,
    lastReviewAt = lastReview?.let { Instant.ofEpochMilli(it) },
)

internal fun MemoryState.toEntity(cardId: Long, profileId: String) = ReviewStateEntity(
    cardId, profileId, stability, difficulty, dueAt.toEpochMilli(), lapses, phase.name, step, lastReviewAt?.toEpochMilli(),
)

/** A card never reviewed has no `review_state` row: it is new and due from its creation. */
internal fun CardEntity.toSnapshot(state: ReviewStateEntity?) = CardSnapshot(
    id = id,
    skillId = skillId,
    memory = state?.toMemory() ?: MemoryState.newCard(Instant.ofEpochMilli(createdAt)),
    status = if (status == CardReviewStatus.ACCEPTED.name) CardStatus.Accepted else CardStatus.Pending,
    position = 0,
)

internal fun SkillEntity.toSnapshot() = SkillSnapshot(id, parentId, level)

internal fun StreakStateEntity.toState() = StreakState(
    count, lastActiveDay?.let { LocalDate.parse(it) }, freezeWeekStart?.let { LocalDate.parse(it) }, freezesUsed,
)

internal fun StreakState.toEntity(profileId: String) =
    StreakStateEntity(profileId, count, lastActiveDay?.toString(), freezeWeekStart?.toString(), freezesUsed)
