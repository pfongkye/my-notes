package dev.pfongkye.ideas.learn.srs

import java.time.Instant

/** Where a card is in its life. Mirrors py-fsrs `State` (Learning, Review, Relearning). */
enum class CardPhase { Learning, Review, Relearning }

/**
 * Scheduling state of one card. It does not depend on the database, so a table row can be mapped to it.
 *
 * [stability] and [difficulty] are null until the first review. [step] is the index in the learning or
 * relearning steps and null in the Review phase. [lapses] counts the Again ratings given in the Review
 * phase (py-fsrs does not count lapses, this counter is our addition).
 */
data class MemoryState(
    val phase: CardPhase = CardPhase.Learning,
    val step: Int? = 0,
    val stability: Double? = null,
    val difficulty: Double? = null,
    val dueAt: Instant,
    val lapses: Int = 0,
    val lastReviewAt: Instant? = null,
) {
    val isNew: Boolean get() = lastReviewAt == null

    companion object {
        /** A card never reviewed, due at [dueAt]. */
        fun newCard(dueAt: Instant) = MemoryState(dueAt = dueAt)
    }
}
