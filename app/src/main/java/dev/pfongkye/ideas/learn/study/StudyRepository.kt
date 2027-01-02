package dev.pfongkye.ideas.learn.study

import androidx.room.withTransaction
import dev.pfongkye.ideas.learn.data.CardEntity
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.data.SkillEntity
import dev.pfongkye.ideas.learn.data.SourceEntity
import dev.pfongkye.ideas.learn.engine.CardSnapshot
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.engine.Mastery
import dev.pfongkye.ideas.learn.engine.SkillSnapshot
import dev.pfongkye.ideas.learn.engine.Xp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Skills, cards and sources of the profiles. Every function takes the `profileId` and never reads or writes a row of
 * another profile. Skill level, mastery and the unlock of a parent are kept up to date here ([refreshSkill]).
 */
class StudyRepository(
    private val db: LearnDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.studyDao()

    fun observeSkills(profileId: String): Flow<List<Skill>> = dao.observeSkills(profileId).map { list -> list.map { it.toModel() } }

    /** The skills of the profile with their accepted card count. */
    suspend fun skills(profileId: String): List<Skill> {
        val counts = dao.acceptedCountBySkill(profileId).associate { it.skillId to it.count }
        return dao.skills(profileId).map { it.toModel(counts[it.id] ?: 0) }
    }

    /** Returns null for a blank title or a parent that is not a skill of this profile. */
    suspend fun createSkill(
        profileId: String,
        title: String,
        language: String,
        parentId: Long? = null,
        prerequisites: List<Long> = emptyList(),
        packId: String? = null,
        packSkillId: String? = null,
    ): Skill? {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return null
        return db.withTransaction {
            if (parentId != null && dao.skill(profileId, parentId) == null) return@withTransaction null
            val entity = SkillEntity(
                profileId = profileId, parentId = parentId, title = trimmed, language = language,
                prerequisites = prerequisites.joinToString(","), position = dao.nextSkillPosition(profileId, parentId),
                packId = packId, packSkillId = packSkillId, createdAt = now(),
            )
            val id = dao.insertSkill(entity)
            if (parentId != null) refreshUnlock(profileId, parentId)
            entity.copy(id = id).toModel()
        }
    }

    suspend fun renameSkill(profileId: String, id: Long, title: String): Boolean {
        val trimmed = title.trim()
        return trimmed.isNotEmpty() && dao.renameSkill(profileId, id, trimmed) > 0
    }

    /** Deletes the skill, its children and their cards. XP stays in the total (see `XpEventEntity`). */
    suspend fun deleteSkill(profileId: String, id: Long): Boolean = db.withTransaction {
        val parent = dao.skill(profileId, id)?.parentId
        val deleted = dao.deleteSkill(profileId, id) > 0
        if (deleted && parent != null) refreshUnlock(profileId, parent)
        deleted
    }

    /**
     * Adds a card. Manual cards are [CardReviewStatus.ACCEPTED] at once, generated cards pass
     * [CardReviewStatus.PENDING]. Returns null when the skill is not the profile's, the prompt or answer is blank, or a
     * multiple choice card has fewer than two options. The answer is added to the options when missing.
     */
    suspend fun createCard(
        profileId: String,
        skillId: Long,
        type: CardType,
        level: DifficultyLevel,
        prompt: String,
        answer: String,
        options: List<String> = emptyList(),
        citation: String = "",
        language: String? = null,
        status: CardReviewStatus = CardReviewStatus.ACCEPTED,
        sourceId: Long? = null,
        translationOf: Long? = null,
    ): Card? = db.withTransaction {
        val skill = dao.skill(profileId, skillId) ?: return@withTransaction null
        val p = prompt.trim()
        val a = answer.trim()
        if (p.isEmpty() || a.isEmpty()) return@withTransaction null
        var opts = options.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (type == CardType.MULTIPLE_CHOICE) {
            if (a !in opts) opts = opts + a
            if (opts.size < 2) return@withTransaction null
        } else {
            opts = emptyList()
        }
        val entity = CardEntity(
            profileId = profileId, skillId = skillId, sourceId = sourceId, type = type.name, level = level.name,
            prompt = p, answer = a, options = encodeOptions(opts), citation = citation.trim(), status = status.name,
            translationOf = translationOf, language = language ?: skill.language, createdAt = now(),
        )
        val id = dao.insertCard(entity)
        refreshSkill(profileId, skillId)
        entity.copy(id = id).toModel()
    }

    suspend fun cards(profileId: String, skillId: Long): List<Card> = dao.cards(profileId, skillId).map { it.toModel() }

    fun observeCards(profileId: String, skillId: Long): Flow<List<Card>> =
        dao.observeCards(profileId, skillId).map { list -> list.map { it.toModel() } }

    suspend fun card(profileId: String, id: Long): Card? = dao.card(profileId, id)?.toModel()

    suspend fun setCardStatus(profileId: String, id: Long, status: CardReviewStatus): Boolean = db.withTransaction {
        val skillId = dao.card(profileId, id)?.skillId ?: return@withTransaction false
        dao.setCardStatus(profileId, id, status.name)
        refreshSkill(profileId, skillId)
        true
    }

    suspend fun deleteCard(profileId: String, id: Long): Boolean = db.withTransaction {
        val skillId = dao.card(profileId, id)?.skillId ?: return@withTransaction false
        dao.deleteCard(profileId, id)
        refreshSkill(profileId, skillId)
        true
    }

    suspend fun createSource(
        profileId: String,
        type: String,
        title: String,
        uri: String? = null,
        licenseId: String = "unknown",
        attribution: String = "",
        retrievedOn: String? = null,
        changedNote: String? = null,
        shareAlike: Boolean = false,
        nonCommercial: Boolean = false,
    ): Long = dao.insertSource(
        SourceEntity(
            profileId = profileId, type = type, uri = uri, title = title, licenseId = licenseId, attribution = attribution,
            retrievedOn = retrievedOn, changedNote = changedNote, shareAlike = shareAlike, nonCommercial = nonCommercial,
            createdAt = now(),
        ),
    )

    suspend fun source(profileId: String, id: Long): SourceEntity? = dao.source(profileId, id)

    /** Accepted and pending cards as engine snapshots, and the skills. Pending cards are mapped but never scheduled. */
    suspend fun snapshots(profileId: String): Pair<List<CardSnapshot>, List<SkillSnapshot>> {
        val states = dao.reviewStates(profileId).associateBy { it.cardId }
        val cards = (dao.cardsWithStatus(profileId, CardReviewStatus.ACCEPTED.name) + dao.cardsWithStatus(profileId, CardReviewStatus.PENDING.name))
            .map { it.toSnapshot(states[it.id]) }
        return cards to dao.skills(profileId).map { it.toSnapshot() }
    }

    /**
     * Recomputes mastery and level of a skill, then the unlock of its parent. Mastery needs 5 or more accepted cards
     * that are all stable (R30.4). The level comes from the XP events of the skill.
     */
    suspend fun refreshSkill(profileId: String, skillId: Long) {
        val skill = dao.skill(profileId, skillId) ?: return
        val states = dao.reviewStates(profileId).associateBy { it.cardId }
        val snapshots = dao.cards(profileId, skillId).map { it.toSnapshot(states[it.id]) }
        val mastered = Mastery.isMastered(snapshots)
        val level = Xp.skillLevel(dao.skillXp(profileId, skillId))
        dao.updateSkillProgress(profileId, skillId, level, mastered)
        skill.parentId?.let { refreshUnlock(profileId, it) }
    }

    /** A skill with children unlocks when all of them are mastered (R30.4). A skill without children is unlocked. */
    private suspend fun refreshUnlock(profileId: String, skillId: Long) {
        val children = dao.children(profileId, skillId)
        val unlocked = children.isEmpty() || Mastery.unlocksParent(children.map { it.mastered })
        dao.setSkillUnlocked(profileId, skillId, unlocked)
    }
}
