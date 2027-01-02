package dev.pfongkye.ideas.learn.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * The database of the Learn module. It is separate from `IdeasDatabase` (file `learn.db`), so deleting one never touches
 * the other. Schemas are exported to `app/schemas/dev.pfongkye.ideas.learn.data.LearnDatabase`. Every table after
 * `learner_profile` carries a `profile_id`.
 *
 * Backup: the file is not yet part of the app backup. Step 7 of the Learn build order adds it next to `ideas.db` in
 * `dev.pfongkye.ideas.backup` (and checks the schema version on restore). Until then a restore leaves it alone.
 */
@Database(
    entities = [
        LearnerProfileEntity::class,
        LearnSettingEntity::class,
        SkillEntity::class,
        SourceEntity::class,
        CardEntity::class,
        ReviewStateEntity::class,
        ReviewLogEntity::class,
        XpEventEntity::class,
        QuizAttemptEntity::class,
        DayProgressEntity::class,
        StreakStateEntity::class,
    ],
    version = LearnDatabase.VERSION,
    exportSchema = true,
)
abstract class LearnDatabase : RoomDatabase() {
    abstract fun dao(): LearnDao

    abstract fun studyDao(): LearnStudyDao

    companion object {
        const val VERSION = 2
        const val FILE_NAME = "learn.db"

        /** One entry per version step after the first, each with a migration test (R22.3). */
        val MIGRATIONS: Array<Migration> = arrayOf(LearnMigration1To2)
    }
}
