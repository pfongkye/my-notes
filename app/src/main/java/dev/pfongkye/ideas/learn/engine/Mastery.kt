package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.CardPhase

/** Chunking and mastery (R30.4). */
object Mastery {
    fun acceptedCards(cards: List<CardSnapshot>) = cards.filter { it.status == CardStatus.Accepted }

    /** A skill holds 5 to 9 atomic cards. Pending cards do not count. */
    fun isChunkSizeValid(cards: List<CardSnapshot>): Boolean =
        acceptedCards(cards).size in LearnTuning.MIN_CHUNK_CARDS..LearnTuning.MAX_CHUNK_CARDS

    /**
     * A skill is mastered when its chunk is stable: at least `MIN_CHUNK_CARDS` accepted cards, and every
     * one of them is in the Review phase with a stability of at least `MASTERY_STABILITY_DAYS`.
     */
    fun isMastered(cards: List<CardSnapshot>): Boolean {
        val c = acceptedCards(cards)
        return c.size >= LearnTuning.MIN_CHUNK_CARDS && c.all {
            it.memory.phase == CardPhase.Review && (it.memory.stability ?: 0.0) >= LearnTuning.MASTERY_STABILITY_DAYS
        }
    }

    /** The parent skill unlocks when it has children and all of them are mastered. */
    fun unlocksParent(childMastered: Collection<Boolean>): Boolean = childMastered.isNotEmpty() && childMastered.all { it }
}
