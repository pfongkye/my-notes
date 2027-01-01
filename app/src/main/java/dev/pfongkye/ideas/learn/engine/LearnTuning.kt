package dev.pfongkye.ideas.learn.engine

import java.time.DayOfWeek

/** Defaults of one kind of profile. The numbers come from the table in docs/learn.md section 6. */
data class LearnerDefaults(
    val targetRetention: Double,
    val newCardsPerDay: Int,
    val maxReviewsPerDay: Int,
    val sessionMinutes: Int,
    val interleaveMix: Int,
    val quizSize: Int,
    val streakFreezesPerWeek: Int,
    val hardFirst: Boolean,
)

/**
 * Every tunable constant of the learning engine is here, so that it can be tuned after device use (R32.2).
 * Values marked "my choice" are not in the spec and are starting points.
 */
object LearnTuning {
    // Profile defaults. Numbers from learn.md section 6. hardFirst: on for adults (R46.1), child value is my choice.
    val ADULT = LearnerDefaults(0.9, 10, 100, 25, 3, 10, 1, hardFirst = true)
    val CHILD = LearnerDefaults(0.9, 5, 40, 15, 2, 8, 2, hardFirst = false)

    // Session builder
    /** Average time per card, used to turn the session length into a card count. My choice. */
    const val SECONDS_PER_CARD = 30
    const val MIN_MIX = 2
    const val MAX_MIX = 4
    /** From this average skill level of a sibling group the mix grows by one. My choice. */
    const val LEVEL_FOR_EXTRA_MIX = 3

    // Weakness of a card (R46.2). weakness = (1 - retrievability) + lapse part + low stability part. My choice.
    const val LAPSE_WEIGHT = 0.25
    const val LAPSE_CAP = 4
    const val LOW_STABILITY_DAYS = 7.0
    const val LOW_STABILITY_BONUS = 0.5

    // Difficulty level unlock (R32.2). Level N+1 unlocks when level N has enough attempts with a high
    // enough success rate and the skill stability reaches a minimum. All values are my choice.
    const val UNLOCK_MIN_ATTEMPTS = 5
    /** Success rate needed at Recognition, Recall and Apply to unlock the next level. */
    val UNLOCK_SUCCESS_RATE = listOf(0.8, 0.8, 0.75)
    /** Minimum skill stability in days to unlock Recall, Apply and Transfer. */
    val UNLOCK_MIN_STABILITY_DAYS = listOf(2.0, 7.0, 21.0)

    // XP (R33). All values are my choice.
    const val BASE_XP = 10.0
    /** Weight per difficulty level: Recognition, Recall, Apply, Transfer. */
    val LEVEL_WEIGHT = listOf(1.0, 1.5, 2.0, 3.0)
    /** XP share per rating: Again, Hard, Good, Easy. */
    val RATING_WEIGHT = listOf(0.2, 0.7, 1.0, 1.1)
    /** Extra XP when the card is overdue, as a share of the XP, reached when the delay equals the scheduled interval. */
    const val OVERDUE_BONUS_MAX = 0.5
    /** Factor when the card is reviewed before its due date. */
    const val EARLY_FACTOR = 0.5
    /** Factor for the first, second, third and fourth repeat of the same quiz on the same day. After that 0. */
    val REPEAT_FACTOR = listOf(0.5, 0.25, 0.1, 0.0)
    /** Factor for a review on the day after a session (R30.3). */
    const val NEXT_DAY_BONUS = 1.25

    /** XP needed to reach skill level 0 to 5 (R33.3). */
    val SKILL_LEVEL_XP = listOf(0, 50, 150, 350, 700, 1200)

    // Mastery (R30.4)
    const val MIN_CHUNK_CARDS = 5
    const val MAX_CHUNK_CARDS = 9
    /** Every card of a skill needs at least this stability to count the skill as mastered. My choice. */
    const val MASTERY_STABILITY_DAYS = 14.0

    // Streak (R33.4)
    val WEEK_START = DayOfWeek.MONDAY
}
