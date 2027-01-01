package dev.pfongkye.ideas.learn.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Queries of the tables added in schema version 2. Every query filters on `profile_id`. */
@Dao
interface LearnStudyDao {
    // Skills
    @Query("SELECT * FROM skill WHERE profile_id = :profileId ORDER BY position, id")
    fun observeSkills(profileId: String): Flow<List<SkillEntity>>

    @Query("SELECT * FROM skill WHERE profile_id = :profileId ORDER BY position, id")
    suspend fun skills(profileId: String): List<SkillEntity>

    @Query("SELECT * FROM skill WHERE profile_id = :profileId AND id = :id")
    suspend fun skill(profileId: String, id: Long): SkillEntity?

    @Query("SELECT * FROM skill WHERE profile_id = :profileId AND parent_id = :parentId ORDER BY position, id")
    suspend fun children(profileId: String, parentId: Long): List<SkillEntity>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM skill WHERE profile_id = :profileId AND parent_id IS :parentId")
    suspend fun nextSkillPosition(profileId: String, parentId: Long?): Int

    @Insert
    suspend fun insertSkill(skill: SkillEntity): Long

    @Query("UPDATE skill SET title = :title WHERE profile_id = :profileId AND id = :id")
    suspend fun renameSkill(profileId: String, id: Long, title: String): Int

    @Query("UPDATE skill SET level = :level, mastered = :mastered WHERE profile_id = :profileId AND id = :id")
    suspend fun updateSkillProgress(profileId: String, id: Long, level: Int, mastered: Boolean)

    @Query("UPDATE skill SET unlocked = :unlocked WHERE profile_id = :profileId AND id = :id")
    suspend fun setSkillUnlocked(profileId: String, id: Long, unlocked: Boolean)

    /** Cards, children and their cards go with the skill (foreign key cascade). */
    @Query("DELETE FROM skill WHERE profile_id = :profileId AND id = :id")
    suspend fun deleteSkill(profileId: String, id: Long): Int

    // Cards
    @Insert
    suspend fun insertCard(card: CardEntity): Long

    @Query("SELECT * FROM card WHERE profile_id = :profileId AND id = :id")
    suspend fun card(profileId: String, id: Long): CardEntity?

    @Query("SELECT * FROM card WHERE profile_id = :profileId AND skill_id = :skillId ORDER BY id")
    fun observeCards(profileId: String, skillId: Long): Flow<List<CardEntity>>

    @Query("SELECT * FROM card WHERE profile_id = :profileId AND skill_id = :skillId ORDER BY id")
    suspend fun cards(profileId: String, skillId: Long): List<CardEntity>

    @Query("SELECT * FROM card WHERE profile_id = :profileId AND status = :status ORDER BY id")
    suspend fun cardsWithStatus(profileId: String, status: String): List<CardEntity>

    @Query("SELECT skill_id, COUNT(*) AS count FROM card WHERE profile_id = :profileId AND status = 'ACCEPTED' GROUP BY skill_id")
    suspend fun acceptedCountBySkill(profileId: String): List<SkillCount>

    @Query("UPDATE card SET status = :status WHERE profile_id = :profileId AND id = :id")
    suspend fun setCardStatus(profileId: String, id: Long, status: String): Int

    @Query("DELETE FROM card WHERE profile_id = :profileId AND id = :id")
    suspend fun deleteCard(profileId: String, id: Long): Int

    // Review state
    @Query("SELECT * FROM review_state WHERE profile_id = :profileId")
    suspend fun reviewStates(profileId: String): List<ReviewStateEntity>

    @Query("SELECT * FROM review_state WHERE profile_id = :profileId AND card_id = :cardId")
    suspend fun reviewState(profileId: String, cardId: Long): ReviewStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putReviewState(state: ReviewStateEntity)

    /** Accepted cards never reviewed, or due at [now]. Uses the `(profile_id, due)` index for the reviewed ones. */
    @Query(
        """SELECT COUNT(*) FROM card c LEFT JOIN review_state r ON r.card_id = c.id
           WHERE c.profile_id = :profileId AND c.status = 'ACCEPTED' AND (r.card_id IS NULL OR r.due <= :now)""",
    )
    suspend fun countDue(profileId: String, now: Long): Int

    // Logs and XP
    @Insert
    suspend fun insertLog(log: ReviewLogEntity): Long

    @Query("SELECT * FROM review_log WHERE profile_id = :profileId ORDER BY reviewed_at, id")
    suspend fun logs(profileId: String): List<ReviewLogEntity>

    @Insert
    suspend fun insertXp(event: XpEventEntity): Long

    @Query("SELECT COALESCE(SUM(xp), 0) FROM xp_event WHERE profile_id = :profileId")
    suspend fun totalXp(profileId: String): Int

    @Query("SELECT COALESCE(SUM(xp), 0) FROM xp_event WHERE profile_id = :profileId AND skill_id = :skillId")
    suspend fun skillXp(profileId: String, skillId: Long): Int

    @Query("SELECT * FROM xp_event WHERE profile_id = :profileId ORDER BY created_at, id")
    suspend fun xpEvents(profileId: String): List<XpEventEntity>

    // Quizzes
    @Insert
    suspend fun insertQuizAttempt(attempt: QuizAttemptEntity): Long

    @Query("SELECT * FROM quiz_attempt WHERE profile_id = :profileId ORDER BY started_at, id")
    suspend fun quizAttempts(profileId: String): List<QuizAttemptEntity>

    // Day progress and streak
    @Query("SELECT * FROM day_progress WHERE profile_id = :profileId AND day = :day")
    suspend fun dayProgress(profileId: String, day: String): DayProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putDayProgress(row: DayProgressEntity)

    @Query("SELECT * FROM streak_state WHERE profile_id = :profileId")
    suspend fun streak(profileId: String): StreakStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putStreak(row: StreakStateEntity)

    // Sources
    @Insert
    suspend fun insertSource(source: SourceEntity): Long

    @Query("SELECT * FROM source WHERE profile_id = :profileId AND id = :id")
    suspend fun source(profileId: String, id: Long): SourceEntity?

    @Query("SELECT * FROM source WHERE profile_id = :profileId ORDER BY id")
    suspend fun sources(profileId: String): List<SourceEntity>
}

/** Row of [LearnStudyDao.acceptedCountBySkill]. */
data class SkillCount(
    @androidx.room.ColumnInfo(name = "skill_id") val skillId: Long,
    val count: Int,
)
