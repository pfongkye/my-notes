package dev.pfongkye.ideas.learn.engine

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Streak state of a profile (R33.4). [freezeWeekStart] and [freezesUsed] track the freezes spent in one
 * week. Weeks start on `LearnTuning.WEEK_START`.
 */
data class StreakState(
    val count: Int = 0,
    val lastActiveDay: LocalDate? = null,
    val freezeWeekStart: LocalDate? = null,
    val freezesUsed: Int = 0,
)

object Streak {
    /**
     * Records a completed session at [at]. A day with at least one session counts. Each missed day since
     * the last active day uses a freeze of its own week while one is left, otherwise the streak resets and
     * the session starts a new one.
     */
    fun recordSession(state: StreakState, at: Instant, zone: ZoneId, freezesPerWeek: Int): StreakState {
        val day = at.atZone(zone).toLocalDate()
        val last = state.lastActiveDay
        if (last != null && !day.isAfter(last)) return state
        val advanced = advance(state, day, freezesPerWeek)
        return advanced.copy(count = advanced.count + 1, lastActiveDay = day)
    }

    /**
     * Streak to show on [now] before any session that day. Missed days before today are settled (freezes
     * used, or reset to 0). Today is not counted as missed yet.
     */
    fun current(state: StreakState, now: Instant, zone: ZoneId, freezesPerWeek: Int): StreakState =
        advance(state, now.atZone(zone).toLocalDate(), freezesPerWeek)

    /** Freezes left in the week of [day] (R33.4: 1 per week for adults, 2 for children). */
    fun freezesLeft(state: StreakState, day: LocalDate, freezesPerWeek: Int): Int {
        val used = if (state.freezeWeekStart == weekStart(day)) state.freezesUsed else 0
        return (freezesPerWeek - used).coerceAtLeast(0)
    }

    /** Settles the days strictly between the last active day and [day]. */
    private fun advance(state: StreakState, day: LocalDate, freezesPerWeek: Int): StreakState {
        val last = state.lastActiveDay ?: return state
        if (state.count == 0) return state
        var s = state
        var missed = last.plusDays(1)
        while (missed.isBefore(day)) {
            val week = weekStart(missed)
            val used = if (s.freezeWeekStart == week) s.freezesUsed else 0
            if (used >= freezesPerWeek) return StreakState(count = 0, lastActiveDay = last, freezeWeekStart = week, freezesUsed = used)
            s = s.copy(freezeWeekStart = week, freezesUsed = used + 1)
            missed = missed.plusDays(1)
        }
        return s
    }

    private fun weekStart(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(LearnTuning.WEEK_START))
}
