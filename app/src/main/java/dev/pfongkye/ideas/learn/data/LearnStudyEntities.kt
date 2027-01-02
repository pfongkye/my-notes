package dev.pfongkye.ideas.learn.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Tables added in schema version 2 (learn.md section 10). Every table has a `profile_id` with a cascade on the profile.
 * Enum-like columns hold the enum name as text (`CardType`, `DifficultyLevel`, `CardReviewStatus` in the study package),
 * so adding a value needs no schema change. Times are epoch milliseconds, days are ISO local dates (`2025-03-10`).
 */

/**
 * One skill of the flat list (step 2) or of a tree (later steps). [parentId] is another skill of the same profile, and
 * deleting a parent deletes its children. [prerequisites] is a comma separated list of skill ids. [packId] and
 * [packSkillId] point to the curriculum pack skill this row was imported from (both null for a skill typed by hand).
 * [level] (0 to 5), [mastered] and [unlocked] are written by the review service.
 */
@Entity(
    tableName = "skill",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(SkillEntity::class, ["id"], ["parent_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [
        Index("profile_id", "parent_id"),
        Index("parent_id"),
        Index("profile_id", "source_pack_id", "pack_skill_id", unique = true),
    ],
)
data class SkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "parent_id") val parentId: Long? = null,
    val title: String,
    val language: String,
    val prerequisites: String = "",
    val position: Int = 0,
    @ColumnInfo(name = "source_pack_id") val packId: String? = null,
    @ColumnInfo(name = "pack_skill_id") val packSkillId: String? = null,
    val level: Int = 0,
    val mastered: Boolean = false,
    val unlocked: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Where a card came from, with the licence fields of learn.md section 12. [licenseId] is `unknown` until read on the
 * source itself. [retrievedOn] is an ISO date.
 */
@Entity(
    tableName = "source",
    foreignKeys = [ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("profile_id")],
)
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    val type: String,
    val uri: String? = null,
    val title: String,
    @ColumnInfo(name = "license_id") val licenseId: String = "unknown",
    val attribution: String = "",
    @ColumnInfo(name = "retrieved_on") val retrievedOn: String? = null,
    @ColumnInfo(name = "changed_note") val changedNote: String? = null,
    @ColumnInfo(name = "share_alike") val shareAlike: Boolean = false,
    @ColumnInfo(name = "non_commercial") val nonCommercial: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * One flashcard. [options] is a JSON array of strings (multiple choice), [status] is pending, accepted or rejected.
 * Only accepted cards are scheduled. [translationOf] links a translated card to its original.
 */
@Entity(
    tableName = "card",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(SkillEntity::class, ["id"], ["skill_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(SourceEntity::class, ["id"], ["source_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(CardEntity::class, ["id"], ["translation_of"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [
        Index("profile_id", "skill_id"),
        Index("profile_id", "status"),
        Index("skill_id"),
        Index("source_id"),
        Index("translation_of"),
    ],
)
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "skill_id") val skillId: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long? = null,
    val type: String,
    val level: String,
    val prompt: String,
    val answer: String,
    val options: String = "[]",
    val citation: String = "",
    val status: String,
    @ColumnInfo(name = "translation_of") val translationOf: Long? = null,
    val language: String,
    val flagged: Boolean = false,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * The FSRS state of one reviewed card. A card without a row was never reviewed and is due from its `created_at`.
 * [phase] is a `CardPhase` name, [step] is null in the Review phase.
 */
@Entity(
    tableName = "review_state",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(CardEntity::class, ["id"], ["card_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profile_id", "due")],
)
data class ReviewStateEntity(
    @PrimaryKey @ColumnInfo(name = "card_id") val cardId: Long,
    @ColumnInfo(name = "profile_id") val profileId: String,
    val stability: Double?,
    val difficulty: Double?,
    val due: Long,
    val lapses: Int,
    val phase: String,
    val step: Int?,
    @ColumnInfo(name = "last_review") val lastReview: Long?,
)

/** One review. [rating] is 1 to 4, [confidence] a `Confidence` name or null, [level] the card level at that time. */
@Entity(
    tableName = "review_log",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(CardEntity::class, ["id"], ["card_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profile_id", "reviewed_at"), Index("card_id")],
)
data class ReviewLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "card_id") val cardId: Long,
    @ColumnInfo(name = "skill_id") val skillId: Long,
    val level: String,
    val rating: Int,
    val confidence: String? = null,
    @ColumnInfo(name = "reviewed_at") val reviewedAt: Long,
    @ColumnInfo(name = "stability_before") val stabilityBefore: Double? = null,
    @ColumnInfo(name = "stability_after") val stabilityAfter: Double? = null,
)

/**
 * XP earned. [skillId] and [cardId] become null when the skill or the card is deleted, so the total XP of the profile
 * does not drop (my choice, the other tables cascade).
 */
@Entity(
    tableName = "xp_event",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(SkillEntity::class, ["id"], ["skill_id"], onDelete = ForeignKey.SET_NULL),
        ForeignKey(CardEntity::class, ["id"], ["card_id"], onDelete = ForeignKey.SET_NULL),
    ],
    indices = [Index("profile_id", "created_at"), Index("skill_id"), Index("card_id")],
)
data class XpEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "skill_id") val skillId: Long?,
    @ColumnInfo(name = "card_id") val cardId: Long?,
    val xp: Int,
    val reason: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/** One attempt at a quiz (step 3 onward). [quizKey] names the quiz so repeats of the same quiz on one day can be counted. */
@Entity(
    tableName = "quiz_attempt",
    foreignKeys = [
        ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE),
        ForeignKey(SkillEntity::class, ["id"], ["skill_id"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("profile_id", "started_at"), Index("skill_id")],
)
data class QuizAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "profile_id") val profileId: String,
    @ColumnInfo(name = "skill_id") val skillId: Long?,
    @ColumnInfo(name = "quiz_key") val quizKey: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    val total: Int = 0,
    val correct: Int = 0,
    val xp: Int = 0,
)

/** What a profile did on one local day ([day] is an ISO date). [seconds] is the study time. */
@Entity(
    tableName = "day_progress",
    primaryKeys = ["profile_id", "day"],
    foreignKeys = [ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE)],
)
data class DayProgressEntity(
    @ColumnInfo(name = "profile_id") val profileId: String,
    val day: String,
    val reviews: Int = 0,
    @ColumnInfo(name = "new_cards") val newCards: Int = 0,
    val sessions: Int = 0,
    val seconds: Int = 0,
    val xp: Int = 0,
)

/** The streak of a profile, the fields of the engine `StreakState`. Days are ISO dates. */
@Entity(
    tableName = "streak_state",
    foreignKeys = [ForeignKey(LearnerProfileEntity::class, ["id"], ["profile_id"], onDelete = ForeignKey.CASCADE)],
)
data class StreakStateEntity(
    @PrimaryKey @ColumnInfo(name = "profile_id") val profileId: String,
    val count: Int,
    @ColumnInfo(name = "last_active_day") val lastActiveDay: String?,
    @ColumnInfo(name = "freeze_week_start") val freezeWeekStart: String?,
    @ColumnInfo(name = "freezes_used") val freezesUsed: Int,
)
