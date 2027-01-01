package dev.pfongkye.ideas.learn.srs

import java.time.Duration

/**
 * Settings of the scheduler.
 *
 * Defaults mirror the py-fsrs `Scheduler` constructor: desired retention 0.9, learning steps of 1 and
 * 10 minutes, relearning step of 10 minutes, maximum interval 36500 days. Fuzz is off by default here
 * (py-fsrs turns it on), because the caller chooses it per profile.
 *
 * Same-day short-term scheduling: py-fsrs has no separate switch. It schedules a card inside the day
 * through the learning and relearning steps, and it uses the short-term stability formula when a card is
 * reviewed less than one day after its last review. We mirror that. Empty [learningSteps] and
 * [relearningSteps] switch the sub-day steps off, so every review gets an interval of at least 1 day.
 * [sameDayShortTerm] is a convenience flag that does this without losing the step lists (our addition).
 */
data class FsrsConfig(
    val parameters: List<Double> = FsrsParameters.DEFAULT,
    val desiredRetention: Double = 0.9,
    val learningSteps: List<Duration> = listOf(Duration.ofMinutes(1), Duration.ofMinutes(10)),
    val relearningSteps: List<Duration> = listOf(Duration.ofMinutes(10)),
    val maximumIntervalDays: Int = 36500,
    val enableFuzz: Boolean = false,
    val fuzzSeed: Long = 0L,
    val sameDayShortTerm: Boolean = true,
) {
    init {
        FsrsParameters.validate(parameters)
        require(desiredRetention > 0.0 && desiredRetention < 1.0) { "desiredRetention must be in (0, 1)" }
        require(maximumIntervalDays >= 1) { "maximumIntervalDays must be at least 1" }
    }

    internal val effectiveLearningSteps get() = if (sameDayShortTerm) learningSteps else emptyList()
    internal val effectiveRelearningSteps get() = if (sameDayShortTerm) relearningSteps else emptyList()
}

object FsrsParameters {
    const val STABILITY_MIN = 0.001
    const val DEFAULT_DECAY = 0.1542

    /** The 21 FSRS-6 default parameters, as in py-fsrs `DEFAULT_PARAMETERS`. */
    val DEFAULT: List<Double> = listOf(
        0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666, 0.796,
        1.4835, 0.0614, 0.2629, 1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, DEFAULT_DECAY,
    )

    private val LOWER = listOf(
        STABILITY_MIN, STABILITY_MIN, STABILITY_MIN, STABILITY_MIN, 1.0, 0.001, 0.001, 0.001, 0.0,
        0.0, 0.001, 0.001, 0.001, 0.001, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.1,
    )
    private val UPPER = listOf(
        100.0, 100.0, 100.0, 100.0, 10.0, 4.0, 4.0, 0.75, 4.5, 0.8, 3.5, 5.0, 0.25, 0.9, 4.0, 1.0,
        6.0, 2.0, 2.0, 0.8, 0.8,
    )

    fun validate(parameters: List<Double>) {
        require(parameters.size == LOWER.size) { "Expected ${LOWER.size} parameters, got ${parameters.size}" }
        val bad = parameters.indices.filter { parameters[it] !in LOWER[it]..UPPER[it] }
        require(bad.isEmpty()) { "Parameters out of bounds at indexes $bad" }
    }
}
