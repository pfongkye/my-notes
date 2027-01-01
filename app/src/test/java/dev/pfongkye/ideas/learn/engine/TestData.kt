package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.CardPhase
import dev.pfongkye.ideas.learn.srs.MemoryState
import java.time.Duration
import java.time.Instant

internal val NOW: Instant = Instant.parse("2025-03-10T09:00:00Z")

/** A reviewed card that became due [dueAgoHours] hours before [NOW]. */
internal fun reviewed(
    id: Long,
    skill: Long,
    dueAgoHours: Long = 1,
    stability: Double = 10.0,
    lapses: Int = 0,
    status: CardStatus = CardStatus.Accepted,
    phase: CardPhase = CardPhase.Review,
): CardSnapshot {
    val due = NOW.minus(Duration.ofHours(dueAgoHours))
    return CardSnapshot(
        id, skill,
        MemoryState(phase, if (phase == CardPhase.Review) null else 0, stability, 5.0, due, lapses, due.minus(Duration.ofDays(stability.toLong().coerceAtLeast(1)))),
        status,
    )
}

internal fun fresh(id: Long, skill: Long, status: CardStatus = CardStatus.Accepted, position: Int = id.toInt()) =
    CardSnapshot(id, skill, MemoryState.newCard(NOW.minusSeconds(60)), status, position)

internal fun siblings(vararg ids: Long, parent: Long = 100, level: Int = 0) = ids.map { SkillSnapshot(it, parent, level) }

internal fun settings(
    newPerDay: Int = 10, maxReviews: Int = 100, minutes: Int = 25, interleave: Boolean = true,
    mix: Int = 3, hardFirst: Boolean = false,
) = SessionSettings(newPerDay, maxReviews, minutes, interleave, mix, hardFirst)
