package dev.pfongkye.ideas.learn.study

import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.CalibrationNote
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.srs.Rating
import java.time.Duration

/** The study screens that sit on top of the Learn home. Null means the home itself. */
enum class StudyScreen { REVIEW, SKILLS, CARDS, CARD_FORM }

/** Where a review session is. */
enum class ReviewStage { LOADING, ASKING, ANSWER, BREAK, EMPTY, FINISHED }

/** What the last rating gave, shown above the next card. */
data class ReviewFeedback(val xp: Int, val calibration: CalibrationNote?)

data class ReviewCardUi(
    val id: Long,
    val prompt: String,
    val answer: String,
    val options: List<String>,
    val type: CardType,
    val level: DifficultyLevel,
) {
    /** Recall and Transfer cards ask for a confidence before the answer shows (R30.2). */
    val asksConfidence: Boolean get() = level == DifficultyLevel.Recall || level == DifficultyLevel.Transfer

    /** Apply cards need a typed attempt before the worked example shows (R30.5). */
    val needsAttempt: Boolean get() = level == DifficultyLevel.Apply

    val isChoice: Boolean get() = options.isNotEmpty()
}

data class ReviewUi(
    val stage: ReviewStage = ReviewStage.LOADING,
    val card: ReviewCardUi? = null,
    /** Cards reviewed in this session, and the session size. */
    val done: Int = 0,
    val total: Int = 0,
    val confidence: Confidence? = null,
    val attempt: String = "",
    val picked: Int? = null,
    val intervals: Map<Rating, Duration> = emptyMap(),
    val feedback: ReviewFeedback? = null,
    val breakReason: BreakReason? = null,
    val emptyReason: EmptyReason? = null,
    val sessionXp: Int = 0,
    val totalXp: Int = 0,
    val streak: Int = 0,
) {
    /** True when the user has done what the card asks before the answer may show. */
    val canReveal: Boolean
        get() {
            val c = card ?: return false
            return when {
                c.isChoice -> picked != null
                c.needsAttempt -> attempt.isNotBlank()
                c.asksConfidence -> confidence != null
                else -> true
            }
        }
}

data class StudyState(
    val screen: StudyScreen? = null,
    val summary: StudySummary = StudySummary(),
    val skills: List<Skill> = emptyList(),
    /** The skill of the card list and the card form. */
    val skillId: Long? = null,
    val cards: List<Card> = emptyList(),
    val review: ReviewUi = ReviewUi(),
) {
    val skill: Skill? get() = skills.firstOrNull { it.id == skillId }
}

class StudyActions(
    val onOpenReview: () -> Unit = {},
    val onOpenSkills: () -> Unit = {},
    val onBack: () -> Unit = {},
    // Review
    val onConfidence: (Confidence) -> Unit = {},
    val onAttempt: (String) -> Unit = {},
    val onPick: (Int) -> Unit = {},
    val onReveal: () -> Unit = {},
    val onRate: (Rating) -> Unit = {},
    val onNewSession: () -> Unit = {},
    // Skills and cards
    val onAddSkill: (String) -> Unit = {},
    val onRenameSkill: (Long, String) -> Unit = { _, _ -> },
    val onDeleteSkill: (Long) -> Unit = {},
    val onOpenCards: (Long) -> Unit = {},
    val onNewCard: () -> Unit = {},
    val onSaveCard: (CardType, DifficultyLevel, prompt: String, answer: String, options: String) -> Unit = { _, _, _, _, _ -> },
    val onDeleteCard: (Long) -> Unit = {},
)
