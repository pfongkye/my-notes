package dev.pfongkye.ideas.learn.engine

import dev.pfongkye.ideas.learn.srs.MemoryState

/** Pending cards wait for the user or a parent to accept them and are never scheduled. */
enum class CardStatus { Pending, Accepted }

/** Read-only view of a card, independent of the database. [position] is the authoring order. */
data class CardSnapshot(
    val id: Long,
    val skillId: Long,
    val memory: MemoryState,
    val status: CardStatus = CardStatus.Accepted,
    val position: Int = 0,
)

/** Read-only view of a skill. Skills with the same [parentId] are siblings. [level] is 0 to 5. */
data class SkillSnapshot(
    val id: Long,
    val parentId: Long? = null,
    val level: Int = 0,
)

/** The four difficulty levels of R32.1, from easiest to hardest. */
enum class DifficultyLevel { Recognition, Recall, Apply, Transfer }
