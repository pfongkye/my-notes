package dev.pfongkye.ideas.learn.study

import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.CalibrationNote
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.engine.Xp
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.srs.CardPhase
import dev.pfongkye.ideas.learn.srs.MemoryState
import dev.pfongkye.ideas.learn.srs.Rating
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewServiceTest {
    private val fx = StudyFixture()

    @After
    fun tearDown() = fx.close()

    private suspend fun started(p: String) = fx.service.startSession(p) as StartResult.Started

    private suspend fun setting(p: String, key: String, value: Int) = fx.learn.settings.put(p, mapOf("default.$key" to value.toString()))

    private suspend fun cards(p: String, skill: Long, n: Int) = (1..n).map { fx.card(p, skill, "Q$it", "A$it") }

    @Test
    fun aFullReviewPersistsStateLogXpDayProgressAndStreak() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val cs = cards(p, s.id, 3)
        assertEquals(StudySummary(dueCount = 3, totalXp = 0, streak = 0), fx.service.summary(p))

        var session = started(p).session
        assertEquals(cs.map { it.id }.toSet(), session.cardIds.toSet())
        var totalXp = 0
        for ((i, id) in session.cardIds.withIndex()) {
            fx.now = fx.now.plusSeconds(20)
            val r = fx.service.rate(session, id, Rating.Good, Confidence.Medium)
            session = r.session
            totalXp += r.xp
            assertEquals(i + 1, session.reviews)
            assertNull(r.calibration)
        }
        // 3 x Recall x Good, on time and first attempt.
        assertEquals(3 * 15, totalXp)

        // FSRS state: a new card rated Good moves to the second learning step (10 minutes).
        val state = fx.dao.reviewState(p, session.cardIds.last())!!.toMemory()
        assertEquals(CardPhase.Learning, state.phase)
        assertEquals(1, state.step)
        assertTrue(state.stability!! > 0)
        assertEquals(fx.now, state.lastReviewAt)
        assertEquals(state.lastReviewAt!!.plus(Duration.ofMinutes(10)), state.dueAt)

        assertEquals(3, fx.dao.logs(p).size)
        assertEquals(listOf(3, 3, 3), fx.dao.logs(p).map { it.rating })
        assertEquals(listOf("Medium", "Medium", "Medium"), fx.dao.logs(p).map { it.confidence })
        assertEquals(totalXp, fx.dao.totalXp(p))
        val day = fx.dao.dayProgress(p, "2025-03-10")!!
        assertEquals(3, day.reviews)
        assertEquals(3, day.newCards)
        assertEquals(1, day.sessions)
        assertEquals(60, day.seconds)
        assertEquals(totalXp, day.xp)
        assertEquals(1, fx.dao.streak(p)!!.count)
        assertEquals(StudySummary(dueCount = 0, totalXp = totalXp, streak = 1), fx.service.summary(p))
    }

    @Test
    fun theBuilderUsesTheProfileDefaultsAndPendingOrRejectedCardsAreNeverScheduled() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val accepted = fx.card(p, s.id, "ok", "ok")
        fx.card(p, s.id, "pending", "x", status = CardReviewStatus.PENDING)
        fx.card(p, s.id, "rejected", "x", status = CardReviewStatus.REJECTED)
        val start = started(p)
        assertEquals(listOf(accepted.id), start.plan.cardIds)
        assertEquals(1, fx.service.summary(p).dueCount)
        // An accepted card can be rated, a pending one cannot.
        val pending = fx.repo.cards(p, s.id).first { it.status == CardReviewStatus.PENDING }
        assertTrue(runCatching { fx.service.rate(start.session, pending.id, Rating.Good) }.exceptionOrNull() is IllegalArgumentException)
        // Accepting it later makes it appear.
        fx.repo.setCardStatus(p, pending.id, CardReviewStatus.ACCEPTED)
        assertEquals(2, started(p).plan.cardIds.size)
    }

    @Test
    fun onlyPendingCardsMeansNoCardsDue() = runBlocking {
        val p = fx.profile()
        fx.card(p, fx.skill(p).id, status = CardReviewStatus.PENDING)
        assertEquals(StartResult.Empty(EmptyReason.NoCardsDue), fx.service.startSession(p))
        assertEquals(0, fx.service.summary(p).dueCount)
    }

    @Test
    fun confidentAndWrongGivesTheCalibrationNoteAndOnlyThen() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val cs = cards(p, s.id, 3)
        val session = started(p).session
        assertEquals(CalibrationNote.Overconfident, fx.service.rate(session, cs[0].id, Rating.Again, Confidence.High).calibration)
        assertNull(fx.service.rate(session, cs[1].id, Rating.Again, Confidence.Medium).calibration)
        assertNull(fx.service.rate(session, cs[2].id, Rating.Good, Confidence.High).calibration)
        assertNull(fx.service.rate(session, cs[2].id, Rating.Again, null).calibration)
    }

    @Test
    fun againKeepsTheCardDueSoonAndItsIntervalsAreShown() = runBlocking {
        val p = fx.profile()
        val c = fx.card(p, fx.skill(p).id)
        val intervals = fx.service.intervals(p, c.id)
        assertEquals(Rating.entries.toSet(), intervals.keys)
        assertEquals(Duration.ofMinutes(1), intervals.getValue(Rating.Again))
        assertEquals(Duration.ofMinutes(10), intervals.getValue(Rating.Good))
        assertTrue(intervals.getValue(Rating.Easy) >= Duration.ofDays(1))
        val r = fx.service.rate(started(p).session, c.id, Rating.Again)
        assertEquals(fx.now.plus(Duration.ofMinutes(1)), r.nextDue)
    }

    @Test
    fun newCardsPerDayHoldsAcrossSessionsAndResetsOnADayChangeInTheZone() = runBlocking {
        val p = fx.profile("Leo", LearnerKind.CHILD)
        val s = fx.skill(p)
        cards(p, s.id, 8)
        fx.now = Instant.parse("2025-03-10T23:30:00Z")
        val first = started(p)
        assertEquals(5, first.plan.newCount)
        var session = first.session
        for (id in first.plan.cardIds) session = fx.service.rate(session, id, Rating.Good).session

        // Same local day, 20 minutes later: the five cards are due again, no new card is allowed.
        fx.now = fx.now.plus(Duration.ofMinutes(20))
        val second = started(p)
        assertEquals(0, second.plan.newCount)
        assertEquals(5, second.plan.dueCount)
        assertEquals(5, fx.dao.dayProgress(p, "2025-03-10")!!.newCards)

        // The same instant is the next local day in Auckland: a fresh day, new cards again.
        fx.zone = ZoneId.of("Pacific/Auckland")
        val nextDay = started(p)
        assertEquals(3, nextDay.plan.newCount)
        assertEquals(5, nextDay.plan.dueCount)
        assertEquals(null, fx.dao.dayProgress(p, "2025-03-11"))
    }

    @Test
    fun whenTheNewCardLimitIsUsedUpAndNothingElseIsDueTheStartIsEmptyForTheDay() = runBlocking {
        val p = fx.profile("Leo", LearnerKind.CHILD)
        val s = fx.skill(p)
        cards(p, s.id, 7)
        val first = started(p)
        var session = first.session
        for (id in first.plan.cardIds) session = fx.service.rate(session, id, Rating.Good).session
        assertEquals(StartResult.Empty(EmptyReason.DailyLimit), fx.service.startSession(p))
    }

    @Test
    fun maxReviewsPerDayCutsTheSessionAndTheBreakPromptAppears() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        setting(p, "max_reviews_per_day", 2)
        cards(p, s.id, 4)
        val start = started(p)
        assertEquals(2, start.plan.cardIds.size)
        val r1 = fx.service.rate(start.session, start.plan.cardIds[0], Rating.Good)
        assertNull(r1.breakReason)
        val r2 = fx.service.rate(r1.session, start.plan.cardIds[1], Rating.Good)
        assertEquals(BreakReason.DailyCap, r2.breakReason)
        fx.now = fx.now.plus(Duration.ofHours(1))
        assertEquals(StartResult.Empty(EmptyReason.DailyLimit), fx.service.startSession(p))
    }

    @Test
    fun theSessionLengthEndsInABreakPrompt() = runBlocking {
        val p = fx.profile()
        setting(p, "session_minutes", 1)
        cards(p, fx.skill(p).id, 2)
        val start = started(p)
        fx.now = fx.now.plusSeconds(30)
        val r1 = fx.service.rate(start.session, start.plan.cardIds[0], Rating.Good)
        assertNull(r1.breakReason)
        fx.now = fx.now.plusSeconds(40)
        val r2 = fx.service.rate(r1.session, start.plan.cardIds[1], Rating.Good)
        assertEquals(BreakReason.SessionLength, r2.breakReason)
    }

    @Test
    fun theDailyTimeCapStopsTheSessionAndBlocksTheNextOne() = runBlocking {
        val p = fx.profile("Leo", LearnerKind.CHILD)
        // The child default is 30 minutes.
        assertEquals("30", fx.learn.db.dao().setting(p, "default.daily_time_cap_minutes"))
        setting(p, "daily_time_cap_minutes", 1)
        cards(p, fx.skill(p).id, 3)
        val start = started(p)
        fx.now = fx.now.plusSeconds(70)
        val r = fx.service.rate(start.session, start.plan.cardIds[0], Rating.Good)
        assertEquals(BreakReason.DailyCap, r.breakReason)
        assertEquals(70, fx.dao.dayProgress(p, "2025-03-10")!!.seconds)
        fx.now = fx.now.plus(Duration.ofMinutes(30))
        assertEquals(StartResult.Empty(EmptyReason.TimeCap), fx.service.startSession(p))
        // The next local day starts again.
        fx.now = Instant.parse("2025-03-11T09:00:00Z")
        assertTrue(fx.service.startSession(p) is StartResult.Started)
    }

    @Test
    fun aForgottenScreenCountsAtMostTwoMinutesOfStudyTime() = runBlocking {
        val p = fx.profile()
        val start = started(p.also { cards(it, fx.skill(it).id, 1) })
        fx.now = fx.now.plus(Duration.ofHours(3))
        fx.service.rate(start.session, start.plan.cardIds[0], Rating.Good)
        assertEquals(ReviewService.MAX_SECONDS_PER_CARD, fx.dao.dayProgress(p, fx.now.atZone(ZoneId.of("UTC")).toLocalDate().toString())!!.seconds)
    }

    @Test
    fun theTimeCapIsNotSetForAdultsByDefault() = runBlocking {
        val p = fx.profile()
        assertEquals("0", fx.learn.db.dao().setting(p, "default.daily_time_cap_minutes"))
        assertEquals(0, started(p.also { cards(it, fx.skill(it).id, 1) }).session.timeCapSeconds)
    }

    @Test
    fun theStreakCountsDaysUsesAFreezeAndResets() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        cards(p, s.id, 1)
        suspend fun reviewAt(at: String) {
            fx.now = Instant.parse(at)
            val start = fx.service.startSession(p) as StartResult.Started
            fx.service.rate(start.session, start.plan.cardIds[0], Rating.Again)
        }
        reviewAt("2025-03-10T09:00:00Z") // Monday
        assertEquals(1, fx.service.summary(p).streak)
        reviewAt("2025-03-10T18:00:00Z") // same day: still 1
        assertEquals(1, fx.dao.streak(p)!!.count)
        assertEquals(2, fx.dao.dayProgress(p, "2025-03-10")!!.sessions)
        reviewAt("2025-03-12T09:00:00Z") // Wednesday: Tuesday used the adult freeze
        assertEquals(2, fx.service.summary(p).streak)
        // Friday to Sunday missed with no freeze left this week: the summary already shows 0.
        fx.now = Instant.parse("2025-03-16T09:00:00Z")
        assertEquals(0, fx.service.summary(p).streak)
        reviewAt("2025-03-16T09:00:00Z")
        assertEquals(1, fx.service.summary(p).streak)
    }

    @Test
    fun aChildHasTwoFreezesPerWeek() = runBlocking {
        val p = fx.profile("Leo", LearnerKind.CHILD)
        cards(p, fx.skill(p).id, 1)
        suspend fun reviewAt(at: String) {
            fx.now = Instant.parse(at)
            val start = fx.service.startSession(p) as StartResult.Started
            fx.service.rate(start.session, start.plan.cardIds[0], Rating.Again)
        }
        reviewAt("2025-03-10T09:00:00Z")
        reviewAt("2025-03-13T09:00:00Z") // Tuesday and Wednesday frozen
        assertEquals(2, fx.dao.streak(p)!!.count)
    }

    @Test
    fun theDayAfterASessionEarnsTheBonusOnlyOnTheFirstSessionOfThatDay() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val c = fx.card(p, s.id)
        var start = started(p)
        fx.service.rate(start.session, c.id, Rating.Good)
        assertFalse(start.session.nextDayBonus)

        fx.now = Instant.parse("2025-03-11T09:00:00Z")
        start = started(p)
        assertTrue(start.session.nextDayBonus)
        val before = fx.dao.reviewState(p, c.id)!!.toMemory()
        val r = fx.service.rate(start.session, c.id, Rating.Again)
        assertEquals(Xp.reviewXp(DifficultyLevel.Recall, Rating.Again, before, fx.now, 0, nextDayBonus = true), r.xp)

        // A second session the same day has no bonus.
        fx.now = fx.now.plus(Duration.ofHours(1))
        assertFalse(started(p).session.nextDayBonus)
    }

    @Test
    fun skillLevelRisesWithXpAndIsPersisted() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val cs = cards(p, s.id, 4)
        var session = started(p).session
        var last: RatingResult? = null
        for (c in cs) last = fx.service.rate(session, c.id, Rating.Good).also { session = it.session }
        // 4 x 15 XP = 60, level 1 starts at 50.
        assertEquals(1, last!!.skillLevel)
        assertEquals(1, fx.repo.skills(p).single().level)
        assertEquals(60, last.totalXp)
    }

    @Test
    fun masteryNeedsFiveStableAcceptedCardsAndUnlocksTheParent() = runBlocking {
        val p = fx.profile()
        val parent = fx.skill(p, "Maths")
        val a = fx.skill(p, "Fractions", parent.id)
        val b = fx.skill(p, "Decimals", parent.id)
        assertFalse(fx.repo.skills(p).first { it.id == parent.id }.unlocked)
        val aCards = cards(p, a.id, 5)
        val bCards = cards(p, b.id, 5)
        // Pending cards do not count toward the 5.
        fx.card(p, b.id, "pending", "x", status = CardReviewStatus.PENDING)

        suspend fun stabilise(cs: List<Card>) = cs.forEach {
            val due = fx.now.minus(Duration.ofHours(1))
            fx.dao.putReviewState(MemoryState(CardPhase.Review, null, 30.0, 5.0, due, 0, due.minus(Duration.ofDays(30))).toEntity(it.id, p))
        }
        stabilise(aCards)
        stabilise(bCards.take(4))
        val session = started(p).session
        fx.service.rate(session, aCards[0].id, Rating.Good)
        assertTrue(fx.repo.skills(p).first { it.id == a.id }.mastered)
        assertFalse(fx.repo.skills(p).first { it.id == b.id }.mastered)
        assertFalse(fx.repo.skills(p).first { it.id == parent.id }.unlocked)

        // The fifth card of Decimals is new: the chunk is not stable yet.
        fx.service.rate(session, bCards[0].id, Rating.Good)
        assertFalse(fx.repo.skills(p).first { it.id == b.id }.mastered)
        stabilise(listOf(bCards[4]))
        fx.service.rate(session, bCards[4].id, Rating.Good)
        assertTrue(fx.repo.skills(p).first { it.id == b.id }.mastered)
        assertTrue(fx.repo.skills(p).first { it.id == parent.id }.unlocked)
    }

    @Test
    fun aSkillWithFewerThanFiveCardsIsNotMastered() = runBlocking {
        val p = fx.profile()
        val s = fx.skill(p)
        val cs = cards(p, s.id, 4)
        val due = fx.now.minus(Duration.ofHours(1))
        cs.forEach { fx.dao.putReviewState(MemoryState(CardPhase.Review, null, 30.0, 5.0, due, 0, due.minus(Duration.ofDays(30))).toEntity(it.id, p)) }
        fx.service.rate(started(p).session, cs[0].id, Rating.Good)
        assertFalse(fx.repo.skills(p).single().mastered)
    }

    @Test
    fun profileBNeverSeesProfileAsCards() = runBlocking {
        val a = fx.profile("A")
        val b = fx.profile("B")
        cards(a, fx.skill(a).id, 3)
        val bSkill = fx.skill(b, "B skill")
        assertEquals(StartResult.Empty(EmptyReason.NoCardsDue), fx.service.startSession(b))
        assertEquals(0, fx.service.summary(b).dueCount)
        val bCard = fx.card(b, bSkill.id)
        assertEquals(listOf(bCard.id), started(b).plan.cardIds)
        // A's day progress, streak and XP stay untouched by B's review.
        fx.service.rate(started(b).session, bCard.id, Rating.Good)
        assertNull(fx.dao.streak(a))
        assertEquals(0, fx.dao.totalXp(a))
        assertEquals(3, fx.service.summary(a).dueCount)
    }

    @Test
    fun aDueCardKeepsBeingAnAcceptedCardAfterTheSessionRestarts() = runBlocking {
        val p = fx.profile()
        cards(p, fx.skill(p).id, 3)
        val first = started(p)
        // Stop after one review, then resume: the reviewed card is not due, the other two still are.
        fx.service.rate(first.session, first.plan.cardIds[0], Rating.Good)
        val second = started(p)
        assertEquals(first.plan.cardIds.drop(1).toSet(), second.plan.cardIds.toSet())
        assertEquals(2, second.session.baseProgress.reviewsDone + 1)
    }
}
