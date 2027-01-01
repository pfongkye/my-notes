package dev.pfongkye.ideas.learn.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LearnDao {
    @Query("SELECT * FROM learner_profile ORDER BY created_at, id")
    fun observeProfiles(): Flow<List<LearnerProfileEntity>>

    @Query("SELECT * FROM learner_profile ORDER BY created_at, id")
    suspend fun profiles(): List<LearnerProfileEntity>

    @Query("SELECT * FROM learner_profile WHERE id = :id")
    suspend fun profile(id: String): LearnerProfileEntity?

    @Insert
    suspend fun insertProfile(profile: LearnerProfileEntity)

    @Query("UPDATE learner_profile SET name = :name, avatar = :avatar, level = :level, content_language = :contentLanguage WHERE id = :id")
    suspend fun updateProfile(id: String, name: String, avatar: String, level: String, contentLanguage: String)

    /** Settings rows go with the profile (foreign key cascade). */
    @Query("DELETE FROM learner_profile WHERE id = :id")
    suspend fun deleteProfile(id: String)

    @Query("SELECT * FROM learn_settings WHERE profile_id = :profileId")
    suspend fun settings(profileId: String): List<LearnSettingEntity>

    @Query("SELECT value FROM learn_settings WHERE profile_id = :profileId AND `key` = :key")
    suspend fun setting(profileId: String, key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSettings(rows: List<LearnSettingEntity>)

    @Query("DELETE FROM learn_settings WHERE profile_id = :profileId AND `key` = :key")
    suspend fun removeSetting(profileId: String, key: String)
}
