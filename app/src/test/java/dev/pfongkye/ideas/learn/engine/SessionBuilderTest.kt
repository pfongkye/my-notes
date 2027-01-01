package dev.pfongkye.ideas.learn.engine

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBuilderTest {
    private val builder = SessionBuilder()
    private val skills = siblings(1, 2, 3, 4, 5)

    private fun build(cards: List<CardSnapshot>, s: SessionSettings = settings(), p: DayProgress = DayProgress(), sk: List<SkillSnapshot> = skills) =
        builder.build(cards, sk, s, p, NOW)

    @Test
    fun dueCardsComeMostOverdueFirstWhenInterleavingIsOff() {
        val cards = listOf(reviewed(1, 1, dueAgoHours = 2), reviewed(2, 1, dueAgoHours = 30), reviewed(3, 1, dueAgoHours = 10))
        val plan = build(cards, settings(interleave = false))
        assertEquals(listOf(2L, 3L, 1L), plan.cardIds)
    }

    @Test
    fun cardsNotYetDueAreLeftOut() {
        val later = reviewed(9, 1).let { it.copy(memory = it.memory.copy(dueAt = NOW.plusSeconds(3600))) }
        assertEquals(listOf(1L), build(listOf(reviewed(1, 1), later)).cardIds)
    }

    @Test
    fun pendingCardsAreNeverScheduled() {
        val cards = listOf(reviewed(1, 1), reviewed(2, 2, status = CardStatus.Pending), fresh(3, 3), fresh(4, 3, CardStatus.Pending))
        val plan = build(cards)
        assertEquals(setOf(1L, 3L), plan.cardIds.toSet())
    }

    @Test
    fun newCardsPerDayCapAppliesAndCountsWhatWasDoneToday() {
        val cards = (1L..8).map { fresh(it, 1 + it % 2) }
        val plan = build(cards, settings(newPerDay = 5), DayProgress(newDone = 2, reviewsDone = 2))
        assertEquals(3, plan.newCount)
        assertTrue(CapReason.NewCardsPerDay in plan.cappedBy)
        assertEquals(0, build(cards, settings(newPerDay = 5), DayProgress(newDone = 5)).newCount)
    }

    @Test
    fun dailyReviewCapIncludesReviewsAlreadyDoneAndStopsNewCardsToo() {
        val cards = (1L..10).map { reviewed(it, 1 + it % 3) } + (11L..14).map { fresh(it, 4) }
        val plan = build(cards, settings(maxReviews = 8), DayProgress(newDone = 0, reviewsDone = 3))
        assertEquals(5, plan.cardIds.size)
        assertEquals(5, plan.dueCount)
        assertEquals(0, plan.newCount)
        assertEquals(setOf(CapReason.DailyReviews), plan.cappedBy)
        assertTrue(build(cards, settings(maxReviews = 8), DayProgress(reviewsDone = 8)).cardIds.isEmpty())
    }

    @Test
    fun dueCardsBeforeNewCardsWhenRoomIsShort() {
        val cards = (1L..4).map { reviewed(it, 1 + it % 2) } + (5L..8).map { fresh(it, 3) }
        val plan = build(cards, settings(maxReviews = 6))
        assertEquals(4, plan.dueCount)
        assertEquals(2, plan.newCount)
    }

    @Test
    fun sessionLengthCapsTheNumberOfCards() {
        val cards = (1L..20).map { reviewed(it, 1 + it % 3) }
        val plan = build(cards, settings(minutes = 5))
        assertEquals(5 * 60 / LearnTuning.SECONDS_PER_CARD, plan.cardIds.size)
        assertEquals(setOf(CapReason.SessionLength), plan.cappedBy)
    }

    @Test
    fun whenCapsCutTheListWeakCardsAreKept() {
        val lapsed = reviewed(1, 1, dueAgoHours = 1, stability = 3.0, lapses = 3)
        val solid = (2L..10).map { reviewed(it, 2, dueAgoHours = 5, stability = 40.0) }
        val plan = build(solid + lapsed, settings(maxReviews = 3, interleave = false))
        assertTrue(1L in plan.cardIds)
    }

    @Test
    fun interleavingMixesThreeSiblingSkillsWithoutTwoInARow() {
        val cards = (1L..3).flatMap { s -> (0L..3).map { reviewed(s * 10 + it, s, dueAgoHours = 5 + it + s) } }
        val plan = build(cards, settings(mix = 3))
        val skillOf = cards.associate { it.id to it.skillId }
        val seq = plan.cardIds.map { skillOf.getValue(it) }
        assertEquals(12, seq.size)
        assertEquals(3, plan.mix)
        assertTrue(seq.zipWithNext().none { (a, b) -> a == b })
        assertEquals(3, seq.take(3).toSet().size)
    }

    @Test
    fun aMixOfTwoUsesTwoSkillsAtATime() {
        val cards = (1L..3).flatMap { s -> (0L..3).map { reviewed(s * 10 + it, s, dueAgoHours = 10 - s) } }
        val plan = build(cards, settings(mix = 2))
        val skillOf = cards.associate { it.id to it.skillId }
        val seq = plan.cardIds.map { skillOf.getValue(it) }
        assertEquals(2, plan.mix)
        // Skill 3 joins only when skill 1 has run out (after 4 + 3 cards).
        assertEquals(setOf(1L, 2L), seq.take(7).toSet())
        assertEquals(3L, seq[7])
        assertEquals(12, seq.size)
        // The last cards all belong to skill 3, so only the part before that can alternate.
        assertTrue(seq.take(9).zipWithNext().none { (a, b) -> a == b })
    }

    @Test
    fun fewerSiblingSkillsThanTheMixUseWhatExists() {
        val cards = (1L..2).flatMap { s -> (0L..2).map { reviewed(s * 10 + it, s) } }
        val plan = build(cards, settings(mix = 4), sk = siblings(1, 2))
        assertEquals(2, plan.mix)
        val skillOf = cards.associate { it.id to it.skillId }
        assertTrue(plan.cardIds.map { skillOf.getValue(it) }.zipWithNext().none { (a, b) -> a == b })
        // One sibling only: a single skill, order is kept.
        val one = build((0L..2).map { reviewed(it, 1, dueAgoHours = 10 - it) }, sk = siblings(1))
        assertEquals(1, one.mix)
        assertEquals(3, one.cardIds.size)
    }

    @Test
    fun mixGrowsWithLevelAndStaysBetweenTwoAndFour() {
        assertEquals(3, builder.mixFor(3, listOf(0, 1)))
        assertEquals(4, builder.mixFor(3, listOf(3, 4)))
        assertEquals(4, builder.mixFor(4, listOf(5)))
        assertEquals(2, builder.mixFor(2, listOf(2)))
        assertEquals(3, builder.mixFor(2, listOf(4)))
        assertEquals(2, builder.mixFor(1, emptyList()))
    }

    @Test
    fun interleavingOffKeepsDueOrderAndMayRepeatASkill() {
        val cards = listOf(reviewed(1, 1, 9), reviewed(2, 1, 8), reviewed(3, 2, 7))
        val plan = build(cards, settings(interleave = false))
        assertEquals(listOf(1L, 2L, 3L), plan.cardIds)
        assertEquals(0, plan.mix)
    }

    @Test
    fun separateGroupsAreNotMixedAndAlternativesAvoidRepeats() {
        val twoGroups = siblings(1, 2, parent = 100) + siblings(3, parent = 200)
        val cards = listOf(reviewed(1, 3, 9), reviewed(2, 3, 8), reviewed(3, 1, 7), reviewed(4, 2, 6))
        val seq = build(cards, sk = twoGroups).cardIds
        val skillOf = cards.associate { it.id to it.skillId }
        assertTrue(seq.map { skillOf.getValue(it) }.zipWithNext().none { (a, b) -> a == b })
        // No alternative at all: two cards of the same skill stay together.
        assertEquals(2, build(listOf(reviewed(1, 1), reviewed(2, 1)), sk = siblings(1)).cardIds.size)
    }

    @Test
    fun hardFirstPutsLapsedAndFragileSkillFirst() {
        val easy1 = (0L..2).map { reviewed(10 + it, 1, dueAgoHours = 50, stability = 60.0) }
        val easy2 = (0L..2).map { reviewed(20 + it, 2, dueAgoHours = 40, stability = 60.0) }
        val hard = listOf(reviewed(30, 3, dueAgoHours = 2, stability = 2.0, lapses = 3), reviewed(31, 3, dueAgoHours = 1, stability = 2.5, lapses = 1))
        val cards = easy1 + easy2 + hard
        val off = build(cards, settings(interleave = false, hardFirst = false))
        assertEquals(10L, off.cardIds.first())
        val on = build(cards, settings(interleave = false, hardFirst = true))
        assertEquals(3L, on.hardestSkillId)
        assertEquals(setOf(30L, 31L), on.cardIds.take(2).toSet())
        assertEquals(30L, on.cardIds.first()) // the card with more lapses comes first in the skill
        assertNull(off.hardestSkillId)
        // With interleaving on, the hardest skill still starts the session.
        val mixed = build(cards, settings(interleave = true, hardFirst = true))
        assertTrue(mixed.cardIds.first() in setOf(30L, 31L))
    }

    @Test
    fun weaknessRisesWithLapsesAndLowStability() {
        val solid = reviewed(1, 1, stability = 60.0)
        val lapsed = reviewed(2, 1, stability = 60.0, lapses = 2)
        val fragile = reviewed(3, 1, stability = 2.0)
        assertTrue(builder.weakness(lapsed, NOW) > builder.weakness(solid, NOW))
        assertTrue(builder.weakness(fragile, NOW) > builder.weakness(solid, NOW))
        assertEquals(0.0, builder.weakness(fresh(4, 1), NOW), 0.0)
    }

    @Test
    fun breakPromptAtSessionLengthOrDailyCap() {
        val s = settings(minutes = 25, maxReviews = 100)
        val start = NOW
        assertNull(builder.breakPrompt(start, start.plusSeconds(24 * 60), s, DayProgress(), 10))
        assertEquals(BreakReason.SessionLength, builder.breakPrompt(start, start.plusSeconds(25 * 60), s, DayProgress(), 10))
        assertEquals(BreakReason.DailyCap, builder.breakPrompt(start, start.plusSeconds(60), s, DayProgress(reviewsDone = 95), 5))
        assertNull(builder.breakPrompt(start, start.plusSeconds(60), s, DayProgress(reviewsDone = 95), 4))
    }

    @Test
    fun sessionCounterCountsLocalDay() {
        val zone = ZoneId.of("Pacific/Auckland")
        val starts = listOf("2025-03-09T10:00:00Z", "2025-03-09T20:00:00Z", "2025-03-10T08:00:00Z").map(Instant::parse)
        // In Auckland (UTC+13) 2025-03-09T20:00Z is already March 10.
        assertEquals(2, builder.sessionsToday(starts, Instant.parse("2025-03-10T09:00:00Z"), zone))
        assertEquals(1, builder.sessionsToday(starts, Instant.parse("2025-03-10T09:00:00Z"), ZoneId.of("UTC")))
        assertFalse(builder.sessionsToday(emptyList(), NOW, zone) > 0)
    }

    @Test
    fun defaultsMatchLearnMdTable() {
        assertEquals(10, LearnTuning.ADULT.newCardsPerDay)
        assertEquals(40, LearnTuning.CHILD.maxReviewsPerDay)
        assertEquals(3, SessionSettings.from(LearnTuning.ADULT).interleaveMix)
        assertEquals(2, SessionSettings.from(LearnTuning.CHILD).interleaveMix)
        assertTrue(SessionSettings.from(LearnTuning.ADULT).hardFirst)
    }
}
