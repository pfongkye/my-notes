package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.FsrsScheduler
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** Session settings of a profile (learn.md section 6). */
data class SessionSettings(
    val newCardsPerDay: Int,
    val maxReviewsPerDay: Int,
    val sessionMinutes: Int,
    val interleave: Boolean = true,
    val interleaveMix: Int = 3,
    val hardFirst: Boolean = false,
) {
    companion object {
        fun from(d: LearnerDefaults) =
            SessionSettings(d.newCardsPerDay, d.maxReviewsPerDay, d.sessionMinutes, true, d.interleaveMix, d.hardFirst)
    }
}

/** What the profile already did today. [reviewsDone] counts every review, new cards included (my choice). */
data class DayProgress(val newDone: Int = 0, val reviewsDone: Int = 0)

enum class CapReason { SessionLength, DailyReviews, NewCardsPerDay }

/**
 * An ordered session. [cappedBy] lists every limit that cut the list. [mix] is the interleaving mix used
 * (0 when interleaving is off). [hardestSkillId] is the skill ranked first when hard first is on.
 */
data class SessionPlan(
    val cardIds: List<Long>,
    val dueCount: Int,
    val newCount: Int,
    val cappedBy: Set<CapReason>,
    val mix: Int,
    val hardestSkillId: Long?,
)

enum class BreakReason { SessionLength, DailyCap }

class SessionBuilder(private val scheduler: FsrsScheduler = FsrsScheduler()) {

    /** 0 (worst recall) to well above 1 for lapsed or fragile cards. Used to choose and to rank cards (R46.2). */
    fun weakness(card: CardSnapshot, now: Instant): Double {
        val m = card.memory
        if (m.isNew) return 0.0
        val lapse = LearnTuning.LAPSE_WEIGHT * minOf(m.lapses, LearnTuning.LAPSE_CAP)
        val fragile = if ((m.stability ?: 0.0) < LearnTuning.LOW_STABILITY_DAYS) LearnTuning.LOW_STABILITY_BONUS else 0.0
        return (1.0 - scheduler.retrievability(m, now)) + lapse + fragile
    }

    /** Interleaving mix for a sibling group: the profile mix, plus one at a high average level, kept in 2..4 (R31.1). */
    fun mixFor(baseMix: Int, skillLevels: List<Int>): Int {
        val avg = if (skillLevels.isEmpty()) 0 else skillLevels.sum() / skillLevels.size
        val grown = baseMix + if (avg >= LearnTuning.LEVEL_FOR_EXTRA_MIX) 1 else 0
        return grown.coerceIn(LearnTuning.MIN_MIX, LearnTuning.MAX_MIX)
    }

    fun build(
        cards: List<CardSnapshot>,
        skills: List<SkillSnapshot>,
        settings: SessionSettings,
        progress: DayProgress,
        now: Instant,
    ): SessionPlan {
        val reviewRoom = (settings.maxReviewsPerDay - progress.reviewsDone).coerceAtLeast(0)
        val newRoom = (settings.newCardsPerDay - progress.newDone).coerceAtLeast(0)
        val lengthCards = settings.sessionMinutes * 60 / LearnTuning.SECONDS_PER_CARD
        val capacity = minOf(reviewRoom, lengthCards)

        // Pending cards never enter a session.
        val usable = cards.filter { it.status == CardStatus.Accepted && !it.memory.dueAt.isAfter(now) }
        val due = usable.filter { !it.memory.isNew }
        val fresh = usable.filter { it.memory.isNew }.sortedWith(compareBy({ it.position }, { it.id }))

        val capped = mutableSetOf<CapReason>()
        val dueChosen = due
            .sortedWith(compareByDescending<CardSnapshot> { weakness(it, now) }.thenBy { it.memory.dueAt }.thenBy { it.id })
            .take(capacity)
        if (dueChosen.size < due.size) capped += if (capacity == reviewRoom) CapReason.DailyReviews else CapReason.SessionLength
        val room = capacity - dueChosen.size
        val newChosen = fresh.take(minOf(newRoom, room))
        if (newChosen.size < fresh.size) {
            capped += when {
                newRoom <= room -> CapReason.NewCardsPerDay
                capacity == reviewRoom -> CapReason.DailyReviews
                else -> CapReason.SessionLength
            }
        }

        val skillById = skills.associateBy { it.id }
        val base = dueChosen.sortedWith(compareBy<CardSnapshot> { it.memory.dueAt }.thenBy { it.id }) + newChosen
        val skillRank = rankSkills(base, settings.hardFirst, now)
        val ordered = if (settings.hardFirst) {
            base.sortedWith(
                compareBy<CardSnapshot> { skillRank.getValue(it.skillId) }
                    .thenByDescending { weakness(it, now) }
                    .thenBy { it.position }
                    .thenBy { it.id },
            )
        } else {
            base
        }

        var mixUsed = 0
        val sequence = if (settings.interleave) {
            val (interleaved, mix) = interleave(ordered, skillRank, skillById, settings.interleaveMix)
            mixUsed = mix
            separateSameSkill(interleaved)
        } else {
            ordered
        }
        return SessionPlan(
            cardIds = sequence.map { it.id },
            dueCount = dueChosen.size,
            newCount = newChosen.size,
            cappedBy = capped,
            mix = mixUsed,
            hardestSkillId = if (settings.hardFirst) skillRank.minByOrNull { it.value }?.key else null,
        )
    }

    /** Rank 0 is first. With hard first, the skill with the highest mean weakness of its due cards is first. */
    private fun rankSkills(cards: List<CardSnapshot>, hardFirst: Boolean, now: Instant): Map<Long, Int> {
        val bySkill = cards.groupBy { it.skillId }
        val ids = if (hardFirst) {
            val hardness = bySkill.mapValues { (_, list) ->
                val reviewed = list.filter { !it.memory.isNew }
                if (reviewed.isEmpty()) -1.0 else reviewed.sumOf { weakness(it, now) } / reviewed.size
            }
            bySkill.keys.sortedWith(compareByDescending<Long> { hardness.getValue(it) }.thenBy { it })
        } else {
            cards.map { it.skillId }.distinct()
        }
        return ids.withIndex().associate { it.value to it.index }
    }

    /**
     * Round robin over a window of up to `mix` sibling skills. When a skill runs out, the next sibling joins.
     * A group with fewer skills than the mix uses the skills it has (R31.2). Returns the order and the
     * largest mix used.
     */
    private fun interleave(
        ordered: List<CardSnapshot>,
        skillRank: Map<Long, Int>,
        skills: Map<Long, SkillSnapshot>,
        baseMix: Int,
    ): Pair<List<CardSnapshot>, Int> {
        val queues = ordered.groupBy { it.skillId }.mapValues { ArrayDeque(it.value) }
        val groupOf = { skillId: Long -> skills[skillId]?.parentId }
        val groups = queues.keys.sortedBy { skillRank.getValue(it) }.groupBy(groupOf)
        val out = mutableListOf<CardSnapshot>()
        var maxMix = 0
        for ((_, groupSkills) in groups) {
            val mix = mixFor(baseMix, groupSkills.map { skills[it]?.level ?: 0 })
            maxMix = maxOf(maxMix, minOf(mix, groupSkills.size))
            val waiting = ArrayDeque(groupSkills)
            val window = mutableListOf<Long>()
            while (window.size < mix && waiting.isNotEmpty()) window += waiting.removeFirst()
            var i = 0
            while (window.isNotEmpty()) {
                if (i >= window.size) i = 0
                val q = queues.getValue(window[i])
                out += q.removeFirst()
                if (q.isEmpty()) {
                    window.removeAt(i)
                    if (waiting.isNotEmpty()) window.add(i.coerceAtMost(window.size), waiting.removeFirst())
                } else {
                    i++
                }
            }
        }
        return out to maxMix
    }

    /**
     * Moves cards later in the list forward when that removes two cards of the same skill in a row.
     * It does nothing when no alternative exists.
     */
    private fun separateSameSkill(list: List<CardSnapshot>): List<CardSnapshot> {
        val l = list.toMutableList()
        fun clashes(x: List<CardSnapshot>) = (1 until x.size).count { x[it].skillId == x[it - 1].skillId }
        var i = 1
        while (i < l.size) {
            if (l[i].skillId == l[i - 1].skillId) {
                val before = clashes(l)
                for (j in i + 1 until l.size) {
                    if (l[j].skillId == l[i - 1].skillId) continue
                    val trial = l.toMutableList().also { it.add(i, it.removeAt(j)) }
                    if (clashes(trial) < before) {
                        l.clear()
                        l.addAll(trial)
                        break
                    }
                }
            }
            i++
        }
        return l
    }

    /** Break prompt (R30.3): the session length is reached, or the daily review cap is reached. */
    fun breakPrompt(
        startedAt: Instant,
        now: Instant,
        settings: SessionSettings,
        progress: DayProgress,
        reviewsInSession: Int,
    ): BreakReason? = when {
        Duration.between(startedAt, now) >= Duration.ofMinutes(settings.sessionMinutes.toLong()) -> BreakReason.SessionLength
        progress.reviewsDone + reviewsInSession >= settings.maxReviewsPerDay -> BreakReason.DailyCap
        else -> null
    }

    /** Number of sessions started on the local day of [now] (R46.3). */
    fun sessionsToday(startTimes: List<Instant>, now: Instant, zone: ZoneId): Int {
        val today = now.atZone(zone).toLocalDate()
        return startTimes.count { it.atZone(zone).toLocalDate() == today }
    }
}
