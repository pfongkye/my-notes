package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.MemoryState
import dev.pfongkye.ideas.learn.srs.Rating
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** XP and skill levels (R33.1 to R33.3). All constants are in [LearnTuning]. */
object Xp {
    /**
     * XP of one review: base, times the level weight, times the rating share, times an overdue factor,
     * times the repeat factor, times the next-day bonus. [repeatIndex] is 0 for the first attempt of a quiz
     * that day (see [repeatIndex]). A card never reviewed counts as on time.
     */
    fun reviewXp(
        level: DifficultyLevel,
        rating: Rating,
        before: MemoryState,
        now: Instant,
        repeatIndex: Int = 0,
        nextDayBonus: Boolean = false,
    ): Int {
        val xp = LearnTuning.BASE_XP *
            LearnTuning.LEVEL_WEIGHT[level.ordinal] *
            LearnTuning.RATING_WEIGHT[rating.value - 1] *
            overdueFactor(before, now) *
            repeatFactor(repeatIndex) *
            (if (nextDayBonus) LearnTuning.NEXT_DAY_BONUS else 1.0)
        return xp.roundToInt()
    }

    /** 1 + up to OVERDUE_BONUS_MAX when late, EARLY_FACTOR when early, 1 when on time or new. */
    fun overdueFactor(before: MemoryState, now: Instant): Double {
        val last = before.lastReviewAt ?: return 1.0
        if (now.isBefore(before.dueAt)) return LearnTuning.EARLY_FACTOR
        val scheduledDays = maxOf(Duration.between(last, before.dueAt).toMillis() / DAY_MS, 1.0)
        val overdueDays = Duration.between(before.dueAt, now).toMillis() / DAY_MS
        return 1.0 + LearnTuning.OVERDUE_BONUS_MAX * minOf(overdueDays / scheduledDays, 1.0)
    }

    /** 1.0 for the first attempt, then REPEAT_FACTOR (the third repeat earns less than the second, R33.2). */
    fun repeatFactor(repeatIndex: Int): Double = when {
        repeatIndex <= 0 -> 1.0
        repeatIndex > LearnTuning.REPEAT_FACTOR.size -> 0.0
        else -> LearnTuning.REPEAT_FACTOR[repeatIndex - 1]
    }

    /** Number of earlier attempts of the same quiz on the local day of [now]. */
    fun repeatIndex(earlierAttempts: List<Instant>, now: Instant, zone: ZoneId): Int {
        val today = now.atZone(zone).toLocalDate()
        return earlierAttempts.count { it.atZone(zone).toLocalDate() == today }
    }

    /** True when the last session was on the local day before [now] (R30.3). */
    fun isNextDayReview(lastSessionDay: LocalDate?, now: Instant, zone: ZoneId): Boolean =
        lastSessionDay != null && lastSessionDay.plusDays(1) == now.atZone(zone).toLocalDate()

    /** Skill level 0 to 5 for a skill XP total. */
    fun skillLevel(xp: Int): Int = LearnTuning.SKILL_LEVEL_XP.indexOfLast { xp >= it }.coerceAtLeast(0)

    /** XP still missing for the next level, or null at the top level. */
    fun xpToNextLevel(xp: Int): Int? {
        val level = skillLevel(xp)
        return LearnTuning.SKILL_LEVEL_XP.getOrNull(level + 1)?.let { it - xp }
    }

    private const val DAY_MS = 86_400_000.0
}
