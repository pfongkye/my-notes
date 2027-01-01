package dev.pfongkye.ideas.learn.study

import androidx.room.withTransaction
import dev.pfongkye.ideas.learn.data.DayProgressEntity
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.data.ReviewLogEntity
import dev.pfongkye.ideas.learn.data.XpEventEntity
import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.CalibrationNote
import dev.pfongkye.ideas.learn.engine.Calibration
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DayProgress
import dev.pfongkye.ideas.learn.engine.SessionBuilder
import dev.pfongkye.ideas.learn.engine.SessionPlan
import dev.pfongkye.ideas.learn.engine.SessionSettings
import dev.pfongkye.ideas.learn.engine.Streak
import dev.pfongkye.ideas.learn.engine.StreakState
import dev.pfongkye.ideas.learn.engine.Xp
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.engine.LearnTuning
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import dev.pfongkye.ideas.learn.settings.ProfileSettings
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.srs.FsrsConfig
import dev.pfongkye.ideas.learn.srs.FsrsScheduler
import dev.pfongkye.ideas.learn.srs.MemoryState
import dev.pfongkye.ideas.learn.srs.Rating
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** What the Learn home shows: cards due now, total XP and the streak as of today. */
data class StudySummary(val dueCount: Int = 0, val totalXp: Int = 0, val streak: Int = 0)

/** Why no session could start. */
enum class EmptyReason { NoCardsDue, DailyLimit, TimeCap }

/**
 * A running session. It is a plain value: [ReviewService.rate] returns the next one. [baseProgress] and [baseSeconds] are
 * what the profile had done today when the session started, so caps hold across sessions. [counted] is true once the
 * session is counted in `day_progress` and the streak (on its first review).
 */
data class ReviewSession(
    val profileId: String,
    val cardIds: List<Long>,
    val startedAt: Instant,
    val lastEventAt: Instant,
    val settings: SessionSettings,
    val timeCapSeconds: Int,
    val baseProgress: DayProgress,
    val baseSeconds: Int,
    val nextDayBonus: Boolean,
    val reviews: Int = 0,
    val seconds: Int = 0,
    val sessionXp: Int = 0,
    val counted: Boolean = false,
) {
    val remaining: List<Long> get() = cardIds.drop(reviews)
}

sealed interface StartResult {
    data class Started(val session: ReviewSession, val plan: SessionPlan) : StartResult
    data class Empty(val reason: EmptyReason) : StartResult
}

/** What one rating did. [breakReason] is set when the session must stop for a break. */
data class RatingResult(
    val session: ReviewSession,
    val xp: Int,
    val calibration: CalibrationNote?,
    val nextDue: Instant,
    val interval: Duration,
    val streak: Int,
    val totalXp: Int,
    val skillLevel: Int,
    val skillMastered: Boolean,
    val breakReason: BreakReason?,
)

/**
 * Review sessions of the Learn module (R30, R33). It builds a session with the [SessionBuilder] and the learning
 * defaults of the profile, records ratings with the [FsrsScheduler], and writes the FSRS state, the log, the XP events,
 * the day progress and the streak in one transaction. No AI call is made (R30.6). [clock] and [zone] are injected so
 * tests can move time; the local day is the day of [zone].
 */
class ReviewService(
    private val db: LearnDatabase,
    private val settings: LearnSettingsStore,
    private val repository: StudyRepository,
    private val clock: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val builder: SessionBuilder = SessionBuilder(),
) {
    private val dao = db.studyDao()

    private fun schedulerFor(defaults: LearningDefaults) =
        FsrsScheduler(FsrsConfig(desiredRetention = (defaults.targetRetentionPercent / 100.0).coerceIn(0.7, 0.99)))

    private suspend fun defaultsOf(profileId: String): LearningDefaults = profileSettings(profileId).defaults

    private suspend fun profileSettings(profileId: String): ProfileSettings =
        settings.load(profileId) ?: throw IllegalArgumentException("Unknown profile")

    private suspend fun progressOf(profileId: String, day: String): DayProgressEntity =
        dao.dayProgress(profileId, day) ?: DayProgressEntity(profileId, day)

    private suspend fun streakOf(profileId: String): StreakState = dao.streak(profileId)?.toState() ?: StreakState()

    /** Due count, total XP and the streak as of today (a missed day without a freeze shows 0). */
    suspend fun summary(profileId: String): StudySummary {
        val now = clock()
        val defaults = settings.load(profileId)?.defaults ?: return StudySummary()
        val streak = Streak.current(streakOf(profileId), now, zone(), defaults.streakFreezePerWeek)
        return StudySummary(dao.countDue(profileId, now.toEpochMilli()), dao.totalXp(profileId), streak.count)
    }

    /**
     * Builds a session for the profile. Pending and rejected cards are never included. Limits: new cards and reviews per
     * day, session length and the daily time cap, all counted over every session of the local day.
     */
    suspend fun startSession(profileId: String): StartResult {
        val now = clock()
        val profile = profileSettings(profileId)
        val defaults = profile.defaults
        val day = now.atZone(zone()).toLocalDate().toString()
        val today = progressOf(profileId, day)
        val capSeconds = defaults.dailyTimeCapMinutes * 60
        if (capSeconds > 0 && today.seconds >= capSeconds) return StartResult.Empty(EmptyReason.TimeCap)

        var sessionSettings = SessionSettings(
            newCardsPerDay = defaults.newCardsPerDay,
            maxReviewsPerDay = defaults.maxReviewsPerDay,
            sessionMinutes = defaults.sessionMinutes,
            interleave = defaults.interleavingMix > 1,
            interleaveMix = defaults.interleavingMix,
            hardFirst = LearnTuning.let { if (profile.profile.kind == LearnerKind.CHILD) it.CHILD.hardFirst else it.ADULT.hardFirst },
        )
        if (capSeconds > 0) {
            val leftMinutes = ((capSeconds - today.seconds) + 59) / 60
            sessionSettings = sessionSettings.copy(sessionMinutes = minOf(sessionSettings.sessionMinutes, leftMinutes))
        }
        val progress = DayProgress(newDone = today.newCards, reviewsDone = today.reviews)
        val (cards, skills) = repository.snapshots(profileId)
        val plan = builder.build(cards, skills, sessionSettings, progress, now)
        if (plan.cardIds.isEmpty()) {
            val limited = plan.cappedBy.isNotEmpty() || today.reviews >= defaults.maxReviewsPerDay
            return StartResult.Empty(if (limited) EmptyReason.DailyLimit else EmptyReason.NoCardsDue)
        }
        val streak = streakOf(profileId)
        val session = ReviewSession(
            profileId = profileId,
            cardIds = plan.cardIds,
            startedAt = now,
            lastEventAt = now,
            settings = sessionSettings,
            timeCapSeconds = capSeconds,
            baseProgress = progress,
            baseSeconds = today.seconds,
            nextDayBonus = Xp.isNextDayReview(streak.lastActiveDay, now, zone()),
        )
        return StartResult.Started(session, plan)
    }

    /** The interval each rating would give for [cardId] now, for the four buttons. */
    suspend fun intervals(profileId: String, cardId: Long): Map<Rating, Duration> {
        val defaults = defaultsOf(profileId)
        val card = dao.card(profileId, cardId) ?: return emptyMap()
        val before = dao.reviewState(profileId, cardId)?.toMemory() ?: MemoryState.newCard(Instant.ofEpochMilli(card.createdAt))
        val scheduler = schedulerFor(defaults)
        val now = clock()
        return Rating.entries.associateWith { scheduler.review(before, it, now, cardId).interval }
    }

    /**
     * Records one review of a card of [session]. Throws [IllegalArgumentException] when the card is not an accepted card of
     * the session profile. Time spent counts up to [MAX_SECONDS_PER_CARD] per review, so a forgotten screen adds little.
     */
    suspend fun rate(session: ReviewSession, cardId: Long, rating: Rating, confidence: Confidence? = null): RatingResult {
        val profileId = session.profileId
        val defaults = defaultsOf(profileId)
        val scheduler = schedulerFor(defaults)
        return db.withTransaction {
            val now = clock()
            val zone = zone()
            val card = dao.card(profileId, cardId)
            require(card != null && card.status == CardReviewStatus.ACCEPTED.name) { "Card $cardId is not an accepted card of this profile" }
            val level = enumOr(card.level, DifficultyLevel.Recall)

            val stored = dao.reviewState(profileId, cardId)
            val before = stored?.toMemory() ?: MemoryState.newCard(Instant.ofEpochMilli(card.createdAt))
            val outcome = scheduler.review(before, rating, now, cardId)
            dao.putReviewState(outcome.state.toEntity(cardId, profileId))

            val xp = Xp.reviewXp(level, rating, before, now, repeatIndex = 0, nextDayBonus = session.nextDayBonus)
            dao.insertXp(XpEventEntity(profileId = profileId, skillId = card.skillId, cardId = cardId, xp = xp, reason = "REVIEW", createdAt = now.toEpochMilli()))
            dao.insertLog(
                ReviewLogEntity(
                    profileId = profileId, cardId = cardId, skillId = card.skillId, level = level.name, rating = rating.value,
                    confidence = confidence?.name, reviewedAt = now.toEpochMilli(),
                    stabilityBefore = before.stability, stabilityAfter = outcome.state.stability,
                ),
            )

            val elapsed = Duration.between(session.lastEventAt, now).seconds.coerceIn(0, MAX_SECONDS_PER_CARD.toLong()).toInt()
            val day = now.atZone(zone).toLocalDate().toString()
            val today = progressOf(profileId, day)
            val first = !session.counted
            dao.putDayProgress(
                today.copy(
                    reviews = today.reviews + 1,
                    newCards = today.newCards + if (before.isNew) 1 else 0,
                    sessions = today.sessions + if (first) 1 else 0,
                    seconds = today.seconds + elapsed,
                    xp = today.xp + xp,
                ),
            )
            var streak = streakOf(profileId)
            if (first) {
                streak = Streak.recordSession(streak, now, zone, defaults.streakFreezePerWeek)
                dao.putStreak(streak.toEntity(profileId))
            }
            repository.refreshSkill(profileId, card.skillId)
            val skill = dao.skill(profileId, card.skillId)

            val next = session.copy(
                lastEventAt = now, reviews = session.reviews + 1, seconds = session.seconds + elapsed,
                sessionXp = session.sessionXp + xp, counted = true,
            )
            RatingResult(
                session = next,
                xp = xp,
                calibration = confidence?.let { Calibration.note(it, rating) },
                nextDue = outcome.state.dueAt,
                interval = outcome.interval,
                streak = Streak.current(streak, now, zone, defaults.streakFreezePerWeek).count,
                totalXp = dao.totalXp(profileId),
                skillLevel = skill?.level ?: 0,
                skillMastered = skill?.mastered ?: false,
                breakReason = breakReason(next, now),
            )
        }
    }

    /** The break prompt of R30.3: session length reached, or a daily limit (reviews or time cap) reached. */
    fun breakReason(session: ReviewSession, now: Instant = clock()): BreakReason? {
        if (session.timeCapSeconds > 0 && session.baseSeconds + session.seconds >= session.timeCapSeconds) return BreakReason.DailyCap
        return builder.breakPrompt(session.startedAt, now, session.settings, session.baseProgress, session.reviews)
    }

    companion object {
        /** A review counts at most this many seconds of study time. My choice. */
        const val MAX_SECONDS_PER_CARD = 120
    }
}
