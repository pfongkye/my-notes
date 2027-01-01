/*
 * FSRS-6 scheduler, our own Kotlin implementation.
 *
 * Ported from py-fsrs (fsrs/scheduler.py, version 6.3.5), https://github.com/open-spaced-repetition/py-fsrs
 * MIT License, Copyright (c) 2022 Open Spaced Repetition.
 * The licence text is in app/src/main/assets/licenses/py-fsrs-LICENSE.txt.
 *
 * No code from the FSRS-Kotlin repository is used.
 *
 * Differences from py-fsrs:
 * - Pure functions over [MemoryState] and java.time.Instant, no mutable card objects.
 * - Fuzz uses a seeded random value derived from the config seed, a caller key and the review time,
 *   so the same review replayed gives the same interval. py-fsrs uses the global random module.
 * - Lapses are counted (Again in the Review phase).
 * - Python round() rounds halves to even. Math.rint does the same.
 */
package dev.pfongkye.ideas.learn.srs

import java.time.Duration
import java.time.Instant
import kotlin.math.E
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/** Result of one review. [interval] is the time from the review to the new due date. */
data class ReviewOutcome(val state: MemoryState, val interval: Duration)

class FsrsScheduler(val config: FsrsConfig = FsrsConfig()) {
    private val p = config.parameters
    private val decay = -p[20]
    private val factor = 0.9.pow(1.0 / decay) - 1.0

    /** Probability of recalling the card at [now]. 0 for a card without a review. Whole elapsed days, as py-fsrs. */
    fun retrievability(state: MemoryState, now: Instant): Double {
        val last = state.lastReviewAt ?: return 0.0
        val stability = state.stability ?: return 0.0
        val elapsedDays = max(0L, Duration.between(last, now).toDays())
        return (1.0 + factor * elapsedDays / stability).pow(decay)
    }

    /**
     * Reviews [state] with [rating] at [now]. [fuzzKey] (for example the card id) separates the fuzz
     * of different cards that are reviewed at the same time.
     */
    fun review(state: MemoryState, rating: Rating, now: Instant, fuzzKey: Long = 0L): ReviewOutcome {
        val daysSinceLast = state.lastReviewAt?.let { Duration.between(it, now).toDays() }
        val sameDay = daysSinceLast != null && daysSinceLast < 1
        var phase = state.phase
        var step = state.step
        var stability = state.stability
        var difficulty = state.difficulty
        var lapses = state.lapses
        val interval: Duration

        when (phase) {
            CardPhase.Learning -> {
                val currentStep = step ?: 0
                if (stability == null || difficulty == null) {
                    stability = initialStability(rating)
                    difficulty = initialDifficulty(rating, clamp = true)
                } else {
                    stability = nextStability(state, rating, now, sameDay, difficulty, stability)
                    difficulty = nextDifficulty(difficulty, rating)
                }
                val steps = config.effectiveLearningSteps
                val leave = steps.isEmpty() ||
                    (currentStep >= steps.size && rating != Rating.Again)
                if (leave) {
                    phase = CardPhase.Review
                    step = null
                    interval = nextInterval(stability)
                } else {
                    val r = stepRating(steps, currentStep, rating)
                    step = r.step
                    if (r.graduate) {
                        phase = CardPhase.Review
                        interval = nextInterval(stability)
                    } else {
                        interval = r.interval!!
                    }
                }
            }

            CardPhase.Review -> {
                val s = requireNotNull(stability) { "Review card without stability" }
                val d = requireNotNull(difficulty) { "Review card without difficulty" }
                stability = nextStability(state, rating, now, sameDay, d, s)
                difficulty = nextDifficulty(d, rating)
                if (rating == Rating.Again) lapses += 1
                val steps = config.effectiveRelearningSteps
                if (rating == Rating.Again && steps.isNotEmpty()) {
                    phase = CardPhase.Relearning
                    step = 0
                    interval = steps[0]
                } else {
                    interval = nextInterval(stability)
                }
            }

            CardPhase.Relearning -> {
                val s = requireNotNull(stability) { "Relearning card without stability" }
                val d = requireNotNull(difficulty) { "Relearning card without difficulty" }
                val currentStep = step ?: 0
                stability = nextStability(state, rating, now, sameDay, d, s)
                difficulty = nextDifficulty(d, rating)
                val steps = config.effectiveRelearningSteps
                val leave = steps.isEmpty() ||
                    (currentStep >= steps.size && rating != Rating.Again)
                if (leave) {
                    phase = CardPhase.Review
                    step = null
                    interval = nextInterval(stability)
                } else {
                    val r = stepRating(steps, currentStep, rating)
                    step = r.step
                    if (r.graduate) {
                        phase = CardPhase.Review
                        interval = nextInterval(stability)
                    } else {
                        interval = r.interval!!
                    }
                }
            }
        }

        var finalInterval = interval
        if (config.enableFuzz && phase == CardPhase.Review) {
            val days = finalInterval.toDays().toInt()
            finalInterval = Duration.ofDays(fuzzedDays(days, fuzzRandom(fuzzKey, now)).toLong())
        }
        return ReviewOutcome(
            MemoryState(
                phase = phase,
                step = if (phase == CardPhase.Review) null else step,
                stability = stability,
                difficulty = difficulty,
                dueAt = now.plus(finalInterval),
                lapses = lapses,
                lastReviewAt = now,
            ),
            finalInterval,
        )
    }

    private class StepResult(val step: Int, val interval: Duration?, val graduate: Boolean)

    /** Step handling shared by Learning and Relearning, as in py-fsrs. */
    private fun stepRating(steps: List<Duration>, current: Int, rating: Rating): StepResult = when (rating) {
        Rating.Again -> StepResult(0, steps[0], false)
        Rating.Hard -> {
            val interval = when {
                current == 0 && steps.size == 1 -> steps[0].multipliedBy(3).dividedBy(2)
                current == 0 -> steps[0].plus(steps[1]).dividedBy(2)
                else -> steps[current]
            }
            StepResult(current, interval, false)
        }
        Rating.Good ->
            if (current + 1 == steps.size) StepResult(current, null, true)
            else StepResult(current + 1, steps[current + 1], false)
        Rating.Easy -> StepResult(current, null, true)
    }

    private fun nextStability(
        state: MemoryState,
        rating: Rating,
        now: Instant,
        sameDay: Boolean,
        difficulty: Double,
        stability: Double,
    ): Double = if (sameDay) {
        shortTermStability(stability, rating)
    } else {
        val r = retrievability(state, now)
        val next = if (rating == Rating.Again) forgetStability(difficulty, stability, r)
        else recallStability(difficulty, stability, r, rating)
        max(next, FsrsParameters.STABILITY_MIN)
    }

    private fun clampDifficulty(d: Double) = min(max(d, 1.0), 10.0)

    private fun initialStability(rating: Rating) = max(p[rating.value - 1], FsrsParameters.STABILITY_MIN)

    private fun initialDifficulty(rating: Rating, clamp: Boolean): Double {
        val d = p[4] - E.pow(p[5] * (rating.value - 1)) + 1.0
        return if (clamp) clampDifficulty(d) else d
    }

    /** Whole days, at least 1 and at most the maximum interval, as a Duration. */
    private fun nextInterval(stability: Double): Duration {
        val raw = (stability / factor) * (config.desiredRetention.pow(1.0 / decay) - 1.0)
        val days = min(max(Math.rint(raw), 1.0), config.maximumIntervalDays.toDouble())
        return Duration.ofDays(days.toLong())
    }

    private fun shortTermStability(stability: Double, rating: Rating): Double {
        var increase = E.pow(p[17] * (rating.value - 3 + p[18])) * stability.pow(-p[19])
        if (rating != Rating.Again) increase = max(increase, 1.0)
        return max(stability * increase, FsrsParameters.STABILITY_MIN)
    }

    private fun nextDifficulty(difficulty: Double, rating: Rating): Double {
        val arg1 = initialDifficulty(Rating.Easy, clamp = false)
        val delta = -(p[6] * (rating.value - 3))
        val arg2 = difficulty + (10.0 - difficulty) * delta / 9.0
        return clampDifficulty(p[7] * arg1 + (1 - p[7]) * arg2)
    }

    private fun forgetStability(difficulty: Double, stability: Double, r: Double): Double {
        val longTerm = p[11] * difficulty.pow(-p[12]) * ((stability + 1).pow(p[13]) - 1) * E.pow((1 - r) * p[14])
        val shortTerm = stability / E.pow(p[17] * p[18])
        return min(longTerm, shortTerm)
    }

    private fun recallStability(difficulty: Double, stability: Double, r: Double, rating: Rating): Double {
        val hardPenalty = if (rating == Rating.Hard) p[15] else 1.0
        val easyBonus = if (rating == Rating.Easy) p[16] else 1.0
        return stability * (
            1 + E.pow(p[8]) * (11 - difficulty) * stability.pow(-p[9]) *
                (E.pow((1 - r) * p[10]) - 1) * hardPenalty * easyBonus
            )
    }

    /** Random value in [0, 1) that depends only on the seed, the key and the review time. */
    private fun fuzzRandom(key: Long, now: Instant): Double {
        val mixed = config.fuzzSeed * -7046029254386353131L xor key * -4658895280553007687L xor now.toEpochMilli()
        return Random(mixed).nextDouble()
    }

    /** Fuzzed interval in days for an interval of [days] and a random value [random] in [0, 1). */
    fun fuzzedDays(days: Int, random: Double): Int {
        if (days < 2.5) return days
        val (minIvl, maxIvl) = fuzzRange(days)
        return min(floor(random * (maxIvl - minIvl + 1) + minIvl).toInt(), config.maximumIntervalDays)
    }

    /** Lowest and highest interval after fuzz. */
    fun fuzzRange(days: Int): Pair<Int, Int> {
        var delta = 1.0
        for (range in FUZZ_RANGES) {
            delta += range.factor * max(min(days.toDouble(), range.end) - range.start, 0.0)
        }
        var minIvl = Math.rint(days - delta).toInt()
        var maxIvl = Math.rint(days + delta).toInt()
        minIvl = max(2, minIvl)
        maxIvl = min(maxIvl, config.maximumIntervalDays)
        minIvl = min(minIvl, maxIvl)
        return minIvl to maxIvl
    }

    private class FuzzRange(val start: Double, val end: Double, val factor: Double)

    private companion object {
        val FUZZ_RANGES = listOf(
            FuzzRange(2.5, 7.0, 0.15),
            FuzzRange(7.0, 20.0, 0.1),
            FuzzRange(20.0, Double.POSITIVE_INFINITY, 0.05),
        )
    }
}
