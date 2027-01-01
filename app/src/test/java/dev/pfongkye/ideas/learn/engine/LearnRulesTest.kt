package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.CardPhase
import dev.pfongkye.ideas.learn.srs.MemoryState
import dev.pfongkye.ideas.learn.srs.Rating
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DifficultyUnlockTest {
    private fun stats(vararg v: Pair<Int, Int>) = DifficultyLevel.entries.zip(v.map { LevelStats(it.first, it.second) }).toMap()

    @Test
    fun recognitionIsAlwaysOpen() {
        assertEquals(DifficultyLevel.Recognition, DifficultyUnlock.highestUnlocked(emptyMap(), 100.0))
    }

    @Test
    fun recallNeedsAttemptsSuccessRateAndStability() {
        assertEquals(DifficultyLevel.Recall, DifficultyUnlock.highestUnlocked(stats(5 to 4), 2.0))
        assertEquals(DifficultyLevel.Recognition, DifficultyUnlock.highestUnlocked(stats(4 to 4), 2.0)) // too few attempts
        assertEquals(DifficultyLevel.Recognition, DifficultyUnlock.highestUnlocked(stats(10 to 7), 2.0)) // 70% < 80%
        assertEquals(DifficultyLevel.Recognition, DifficultyUnlock.highestUnlocked(stats(10 to 10), 1.9)) // stability
    }

    @Test
    fun levelsUnlockInOrderUpToTransfer() {
        val all = stats(10 to 9, 10 to 9, 10 to 8)
        assertEquals(DifficultyLevel.Apply, DifficultyUnlock.highestUnlocked(all, 7.0))
        assertEquals(DifficultyLevel.Transfer, DifficultyUnlock.highestUnlocked(all, 21.0))
        // A gap stops the chain: Apply stats alone do not unlock anything above a closed Recall.
        assertEquals(DifficultyLevel.Recognition, DifficultyUnlock.highestUnlocked(stats(10 to 5, 10 to 10, 10 to 10), 50.0))
    }

    @Test
    fun autoPicksHighestUnlockedAndFixedIsHonoured() {
        assertEquals(DifficultyLevel.Apply, DifficultyUnlock.resolve(DifficultySetting.Auto, DifficultyLevel.Apply))
        assertEquals(DifficultyLevel.Recall, DifficultyUnlock.resolve(DifficultySetting.Fixed(DifficultyLevel.Recall), DifficultyLevel.Apply))
        assertTrue(DifficultyUnlock.isUnlocked(DifficultyLevel.Recall, DifficultyLevel.Apply))
        assertFalse(DifficultyUnlock.isUnlocked(DifficultyLevel.Transfer, DifficultyLevel.Apply))
    }

    @Test
    fun skillStabilityIsTheMedianOfAcceptedReviewedCards() {
        val cards = listOf(reviewed(1, 1, stability = 2.0), reviewed(2, 1, stability = 10.0), reviewed(3, 1, stability = 30.0), reviewed(4, 1, stability = 999.0, status = CardStatus.Pending), fresh(5, 1))
        assertEquals(10.0, DifficultyUnlock.skillStability(cards), 0.0)
        assertEquals(0.0, DifficultyUnlock.skillStability(emptyList()), 0.0)
    }
}

class XpTest {
    private val zone = ZoneId.of("UTC")
    private fun memory(dueOffsetHours: Long, intervalDays: Long = 10) = MemoryState(
        CardPhase.Review, null, 10.0, 5.0, NOW.plus(Duration.ofHours(dueOffsetHours)),
        0, NOW.plus(Duration.ofHours(dueOffsetHours)).minus(Duration.ofDays(intervalDays)),
    )

    @Test
    fun xpGrowsWithLevel() {
        val m = memory(0)
        val xp = DifficultyLevel.entries.map { Xp.reviewXp(it, Rating.Good, m, NOW) }
        assertEquals(listOf(10, 15, 20, 30), xp)
    }

    @Test
    fun ratingScalesXp() {
        val m = memory(0)
        val xp = Rating.entries.map { Xp.reviewXp(DifficultyLevel.Recognition, it, m, NOW) }
        assertEquals(listOf(2, 7, 10, 11), xp)
    }

    @Test
    fun overdueCardsEarnMoreAndEarlyReviewsLess() {
        val onTime = Xp.reviewXp(DifficultyLevel.Recall, Rating.Good, memory(0), NOW)
        val late = Xp.reviewXp(DifficultyLevel.Recall, Rating.Good, memory(-5 * 24), NOW) // 5 of 10 days late
        val veryLate = Xp.reviewXp(DifficultyLevel.Recall, Rating.Good, memory(-50 * 24), NOW) // capped
        val early = Xp.reviewXp(DifficultyLevel.Recall, Rating.Good, memory(48), NOW)
        assertEquals(15, onTime)
        assertEquals(19, late) // 15 * 1.25 = 18.75
        assertEquals(23, veryLate) // 15 * 1.5 = 22.5
        assertEquals(8, early) // 15 * 0.5 = 7.5
        assertEquals(1.0, Xp.overdueFactor(MemoryState.newCard(NOW), NOW), 0.0)
    }

    @Test
    fun diminishingRepeatsThirdRepeatEarnsLessThanSecond() {
        val m = memory(0)
        val xp = (0..5).map { Xp.reviewXp(DifficultyLevel.Transfer, Rating.Good, m, NOW, repeatIndex = it) }
        assertEquals(listOf(30, 15, 8, 3, 0, 0), xp)
        assertTrue(xp[3] < xp[2] && xp[2] < xp[1] && xp[1] < xp[0])
    }

    @Test
    fun repeatIndexCountsEarlierAttemptsOnTheLocalDay() {
        val ny = ZoneId.of("America/New_York")
        val attempts = listOf("2025-03-10T03:00:00Z", "2025-03-10T13:00:00Z", "2025-03-10T15:00:00Z").map(Instant::parse)
        val now = Instant.parse("2025-03-10T16:00:00Z")
        assertEquals(3, Xp.repeatIndex(attempts, now, zone))
        // 03:00Z is still March 9 in New York (UTC-4 after the DST change).
        assertEquals(2, Xp.repeatIndex(attempts, now, ny))
        assertEquals(0, Xp.repeatIndex(emptyList(), now, zone))
    }

    @Test
    fun nextDayBonus() {
        val m = memory(0)
        assertEquals(13, Xp.reviewXp(DifficultyLevel.Recognition, Rating.Good, m, NOW, nextDayBonus = true)) // 12.5
        assertTrue(Xp.isNextDayReview(LocalDate.parse("2025-03-09"), NOW, zone))
        assertFalse(Xp.isNextDayReview(LocalDate.parse("2025-03-10"), NOW, zone))
        assertFalse(Xp.isNextDayReview(LocalDate.parse("2025-03-08"), NOW, zone))
        assertFalse(Xp.isNextDayReview(null, NOW, zone))
    }

    @Test
    fun skillLevelsRunFromZeroToFive() {
        assertEquals(0, Xp.skillLevel(0))
        assertEquals(0, Xp.skillLevel(49))
        assertEquals(1, Xp.skillLevel(50))
        assertEquals(3, Xp.skillLevel(350))
        assertEquals(5, Xp.skillLevel(1200))
        assertEquals(5, Xp.skillLevel(99999))
        assertEquals(50, Xp.xpToNextLevel(0))
        assertNull(Xp.xpToNextLevel(1200))
    }
}

class StreakTest {
    private val utc = ZoneId.of("UTC")
    private fun at(s: String) = Instant.parse(s)

    @Test
    fun consecutiveDaysCountAndTwoSessionsOnOneDayCountOnce() {
        var s = StreakState()
        s = Streak.recordSession(s, at("2025-03-10T08:00:00Z"), utc, 1)
        s = Streak.recordSession(s, at("2025-03-10T20:00:00Z"), utc, 1)
        assertEquals(1, s.count)
        s = Streak.recordSession(s, at("2025-03-11T08:00:00Z"), utc, 1)
        assertEquals(2, s.count)
    }

    @Test
    fun oneMissedDayUsesTheFreeze() {
        var s = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 1) // Monday
        s = Streak.recordSession(s, at("2025-03-12T08:00:00Z"), utc, 1) // Wednesday, Tuesday missed
        assertEquals(2, s.count)
        assertEquals(1, s.freezesUsed)
        assertEquals(0, Streak.freezesLeft(s, LocalDate.parse("2025-03-12"), 1))
    }

    @Test
    fun aSecondMissedDayInTheSameWeekResetsAdultsButNotChildren() {
        var adult = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 1) // Monday
        adult = Streak.recordSession(adult, at("2025-03-14T08:00:00Z"), utc, 1) // Friday: Tue, Wed, Thu missed
        assertEquals(1, adult.count)
        var child = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 2)
        child = Streak.recordSession(child, at("2025-03-13T08:00:00Z"), utc, 2) // Tue, Wed missed, 2 freezes
        assertEquals(2, child.count)
        assertEquals(2, child.freezesUsed)
        child = Streak.recordSession(child, at("2025-03-15T08:00:00Z"), utc, 2) // Friday missed, no freeze left
        assertEquals(1, child.count)
    }

    @Test
    fun withoutAnyFreezeAMissedDayResetsToOne() {
        var s = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 0)
        s = Streak.recordSession(s, at("2025-03-11T08:00:00Z"), utc, 0)
        assertEquals(2, s.count)
        s = Streak.recordSession(s, at("2025-03-13T08:00:00Z"), utc, 0)
        assertEquals(1, s.count)
    }

    @Test
    fun freezesRenewAtTheWeekBoundary() {
        var s = Streak.recordSession(StreakState(), at("2025-03-08T08:00:00Z"), utc, 1) // Saturday
        s = Streak.recordSession(s, at("2025-03-10T08:00:00Z"), utc, 1) // Sunday missed (week of Mar 3)
        assertEquals(2, s.count)
        s = Streak.recordSession(s, at("2025-03-12T08:00:00Z"), utc, 1) // Tuesday missed (new week)
        assertEquals(3, s.count)
        assertEquals(1, s.freezesUsed)
        assertEquals(LocalDate.parse("2025-03-10"), s.freezeWeekStart)
        // A missed Sunday and a missed Monday: 2 missed days, Sunday is in the old week, Monday in the new one.
        var t = Streak.recordSession(StreakState(), at("2025-03-08T08:00:00Z"), utc, 1)
        t = Streak.recordSession(t, at("2025-03-11T08:00:00Z"), utc, 1)
        assertEquals(2, t.count)
    }

    @Test
    fun currentStreakDropsToZeroOnlyAfterTheGraceIsUsed() {
        val s = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 1)
        assertEquals(1, Streak.current(s, at("2025-03-10T23:00:00Z"), utc, 1).count)
        assertEquals(1, Streak.current(s, at("2025-03-11T10:00:00Z"), utc, 1).count) // today not over yet
        assertEquals(1, Streak.current(s, at("2025-03-12T10:00:00Z"), utc, 1).count) // Tuesday frozen
        assertEquals(0, Streak.current(s, at("2025-03-13T10:00:00Z"), utc, 1).count) // Tuesday and Wednesday missed
        assertEquals(1, Streak.freezesLeft(s, LocalDate.parse("2025-03-10"), 1))
    }

    @Test
    fun timeZoneDecidesWhichDayASessionBelongsTo() {
        val ny = ZoneId.of("America/New_York")
        // 02:30Z on March 11 is still the evening of March 10 in New York.
        var s = Streak.recordSession(StreakState(), at("2025-03-11T02:30:00Z"), ny, 1)
        assertEquals(LocalDate.parse("2025-03-10"), s.lastActiveDay)
        s = Streak.recordSession(s, at("2025-03-11T15:00:00Z"), ny, 1)
        assertEquals(2, s.count)
        // The same two instants in UTC are both on March 11: one day.
        var u = Streak.recordSession(StreakState(), at("2025-03-11T02:30:00Z"), utc, 1)
        u = Streak.recordSession(u, at("2025-03-11T15:00:00Z"), utc, 1)
        assertEquals(1, u.count)
    }

    @Test
    fun dayAcrossDstChangeIsStillOneDay() {
        val ny = ZoneId.of("America/New_York") // clocks go forward on 2025-03-09
        var s = Streak.recordSession(StreakState(), at("2025-03-09T04:30:00Z"), ny, 0) // Mar 8 23:30 EST
        s = Streak.recordSession(s, at("2025-03-10T03:30:00Z"), ny, 0) // Mar 9 23:30 EDT
        assertEquals(2, s.count)
    }

    @Test
    fun olderSessionsDoNotChangeTheState() {
        val s = Streak.recordSession(StreakState(), at("2025-03-10T08:00:00Z"), utc, 1)
        assertEquals(s, Streak.recordSession(s, at("2025-03-09T08:00:00Z"), utc, 1))
    }
}

class MasteryAndCalibrationTest {
    private fun stable(id: Long, stability: Double = 20.0) = reviewed(id, 1, dueAgoHours = 0, stability = stability)

    @Test
    fun chunkIsMasteredWhenEveryAcceptedCardIsStable() {
        val cards = (1L..5).map { stable(it) }
        assertTrue(Mastery.isMastered(cards))
        assertTrue(Mastery.isChunkSizeValid(cards))
    }

    @Test
    fun oneFragileLearningOrNewCardBlocksMastery() {
        val base = (1L..5).map { stable(it) }
        assertFalse(Mastery.isMastered(base.dropLast(1) + stable(9, stability = 13.9)))
        assertFalse(Mastery.isMastered(base.dropLast(1) + reviewed(9, 1, stability = 30.0, phase = CardPhase.Relearning)))
        assertFalse(Mastery.isMastered(base.dropLast(1) + fresh(9, 1)))
    }

    @Test
    fun tooFewCardsAreNotMasteredAndPendingCardsDoNotCount() {
        assertFalse(Mastery.isMastered((1L..4).map { stable(it) }))
        assertFalse(Mastery.isMastered((1L..4).map { stable(it) } + reviewed(9, 1, stability = 99.0, status = CardStatus.Pending)))
        // A pending weak card does not block mastery either.
        assertTrue(Mastery.isMastered((1L..5).map { stable(it) } + reviewed(9, 1, stability = 1.0, status = CardStatus.Pending)))
        assertFalse(Mastery.isChunkSizeValid((1L..10).map { stable(it) }))
    }

    @Test
    fun parentUnlocksWhenAllChildrenAreMastered() {
        assertTrue(Mastery.unlocksParent(listOf(true, true, true)))
        assertFalse(Mastery.unlocksParent(listOf(true, false)))
        assertFalse(Mastery.unlocksParent(emptyList()))
    }

    @Test
    fun calibrationNoteOnlyForHighConfidenceMiss() {
        assertEquals(CalibrationNote.Overconfident, Calibration.note(Confidence.High, Rating.Again))
        assertNull(Calibration.note(Confidence.High, Rating.Good))
        assertNull(Calibration.note(Confidence.High, Rating.Hard))
        assertNull(Calibration.note(Confidence.Medium, Rating.Again))
        assertNull(Calibration.note(Confidence.Low, Rating.Again))
    }
}
