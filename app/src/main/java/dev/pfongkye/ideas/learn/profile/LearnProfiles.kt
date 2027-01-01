package dev.pfongkye.ideas.learn.profile

import androidx.room.withTransaction
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.data.LearnerProfileEntity
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

/** Creates, renames and deletes learner profiles. A new profile gets the defaults of its kind (R23.4, R28.1). */
class LearnProfiles(
    private val db: LearnDatabase,
    private val settings: LearnSettingsStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val dao = db.dao()

    fun observe(): Flow<List<LearnerProfile>> = dao.observeProfiles().map { list -> list.map { it.toModel() } }

    suspend fun list(): List<LearnerProfile> = dao.profiles().map { it.toModel() }

    suspend fun get(id: String): LearnerProfile? = dao.profile(id)?.toModel()

    /** Returns null when [name] is blank. The kind is fixed at creation because it decides the defaults. */
    suspend fun create(
        name: String,
        kind: LearnerKind,
        level: String,
        contentLanguage: ContentLanguage,
        avatar: LearnAvatar = LearnAvatar.BLUE,
    ): LearnerProfile? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val entity = LearnerProfileEntity(newId(), trimmed, avatar.name, kind.name, level.trim(), contentLanguage.name, now())
        db.withTransaction {
            dao.insertProfile(entity)
            settings.put(entity.id, settings.initialRows(kind))
        }
        return entity.toModel()
    }

    /** Changes name, avatar, level and content language. Returns false for a blank name or an unknown profile. */
    suspend fun update(id: String, name: String, level: String, contentLanguage: ContentLanguage, avatar: LearnAvatar): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || dao.profile(id) == null) return false
        dao.updateProfile(id, trimmed, avatar.name, level.trim(), contentLanguage.name)
        return true
    }

    suspend fun rename(id: String, name: String): Boolean {
        val current = dao.profile(id)?.toModel() ?: return false
        return update(id, name, current.level, current.contentLanguage, current.avatar)
    }

    /** Deletes the profile and, through the foreign keys, its settings. Later tables cascade the same way. */
    suspend fun delete(id: String) = dao.deleteProfile(id)

    /**
     * Deletes every Learn row (R22.2). Only `LearnDatabase` is cleared: the other databases, the preferences and the
     * keys are not touched. Keys are removed by the caller, see `LearnComponents.deleteAllData`.
     */
    suspend fun deleteAll() = withContext(Dispatchers.IO) { db.clearAllTables() }
}
