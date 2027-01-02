package dev.pfongkye.ideas.learn.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Version 1 to 2: skills, sources, cards, review state, review log, XP events, quiz attempts, day progress and streak.
 * `learner_profile` and `learn_settings` are not touched. The statements are the ones Room exports in `2.json`.
 */
object LearnMigration1To2 : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (sql in STATEMENTS) db.execSQL(sql)
    }

    private val STATEMENTS = listOf(
        "CREATE TABLE IF NOT EXISTS `skill` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `parent_id` INTEGER, `title` TEXT NOT NULL, `language` TEXT NOT NULL, `prerequisites` TEXT NOT NULL, `position` INTEGER NOT NULL, `source_pack_id` TEXT, `pack_skill_id` TEXT, `level` INTEGER NOT NULL, `mastered` INTEGER NOT NULL, `unlocked` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`parent_id`) REFERENCES `skill`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_skill_profile_id_parent_id` ON `skill` (`profile_id`, `parent_id`)",
        "CREATE INDEX IF NOT EXISTS `index_skill_parent_id` ON `skill` (`parent_id`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_skill_profile_id_source_pack_id_pack_skill_id` ON `skill` (`profile_id`, `source_pack_id`, `pack_skill_id`)",
        "CREATE TABLE IF NOT EXISTS `source` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `type` TEXT NOT NULL, `uri` TEXT, `title` TEXT NOT NULL, `license_id` TEXT NOT NULL, `attribution` TEXT NOT NULL, `retrieved_on` TEXT, `changed_note` TEXT, `share_alike` INTEGER NOT NULL, `non_commercial` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_source_profile_id` ON `source` (`profile_id`)",
        "CREATE TABLE IF NOT EXISTS `card` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `skill_id` INTEGER NOT NULL, `source_id` INTEGER, `type` TEXT NOT NULL, `level` TEXT NOT NULL, `prompt` TEXT NOT NULL, `answer` TEXT NOT NULL, `options` TEXT NOT NULL, `citation` TEXT NOT NULL, `status` TEXT NOT NULL, `translation_of` INTEGER, `language` TEXT NOT NULL, `flagged` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`skill_id`) REFERENCES `skill`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`source_id`) REFERENCES `source`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`translation_of`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_card_profile_id_skill_id` ON `card` (`profile_id`, `skill_id`)",
        "CREATE INDEX IF NOT EXISTS `index_card_profile_id_status` ON `card` (`profile_id`, `status`)",
        "CREATE INDEX IF NOT EXISTS `index_card_skill_id` ON `card` (`skill_id`)",
        "CREATE INDEX IF NOT EXISTS `index_card_source_id` ON `card` (`source_id`)",
        "CREATE INDEX IF NOT EXISTS `index_card_translation_of` ON `card` (`translation_of`)",
        "CREATE TABLE IF NOT EXISTS `review_state` (`card_id` INTEGER NOT NULL, `profile_id` TEXT NOT NULL, `stability` REAL, `difficulty` REAL, `due` INTEGER NOT NULL, `lapses` INTEGER NOT NULL, `phase` TEXT NOT NULL, `step` INTEGER, `last_review` INTEGER, PRIMARY KEY(`card_id`), FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_review_state_profile_id_due` ON `review_state` (`profile_id`, `due`)",
        "CREATE TABLE IF NOT EXISTS `review_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `card_id` INTEGER NOT NULL, `skill_id` INTEGER NOT NULL, `level` TEXT NOT NULL, `rating` INTEGER NOT NULL, `confidence` TEXT, `reviewed_at` INTEGER NOT NULL, `stability_before` REAL, `stability_after` REAL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_review_log_profile_id_reviewed_at` ON `review_log` (`profile_id`, `reviewed_at`)",
        "CREATE INDEX IF NOT EXISTS `index_review_log_card_id` ON `review_log` (`card_id`)",
        "CREATE TABLE IF NOT EXISTS `xp_event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `skill_id` INTEGER, `card_id` INTEGER, `xp` INTEGER NOT NULL, `reason` TEXT NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`skill_id`) REFERENCES `skill`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
        "CREATE INDEX IF NOT EXISTS `index_xp_event_profile_id_created_at` ON `xp_event` (`profile_id`, `created_at`)",
        "CREATE INDEX IF NOT EXISTS `index_xp_event_skill_id` ON `xp_event` (`skill_id`)",
        "CREATE INDEX IF NOT EXISTS `index_xp_event_card_id` ON `xp_event` (`card_id`)",
        "CREATE TABLE IF NOT EXISTS `quiz_attempt` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `profile_id` TEXT NOT NULL, `skill_id` INTEGER, `quiz_key` TEXT NOT NULL, `started_at` INTEGER NOT NULL, `finished_at` INTEGER, `total` INTEGER NOT NULL, `correct` INTEGER NOT NULL, `xp` INTEGER NOT NULL, FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`skill_id`) REFERENCES `skill`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE INDEX IF NOT EXISTS `index_quiz_attempt_profile_id_started_at` ON `quiz_attempt` (`profile_id`, `started_at`)",
        "CREATE INDEX IF NOT EXISTS `index_quiz_attempt_skill_id` ON `quiz_attempt` (`skill_id`)",
        "CREATE TABLE IF NOT EXISTS `day_progress` (`profile_id` TEXT NOT NULL, `day` TEXT NOT NULL, `reviews` INTEGER NOT NULL, `new_cards` INTEGER NOT NULL, `sessions` INTEGER NOT NULL, `seconds` INTEGER NOT NULL, `xp` INTEGER NOT NULL, PRIMARY KEY(`profile_id`, `day`), FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "CREATE TABLE IF NOT EXISTS `streak_state` (`profile_id` TEXT NOT NULL, `count` INTEGER NOT NULL, `last_active_day` TEXT, `freeze_week_start` TEXT, `freezes_used` INTEGER NOT NULL, PRIMARY KEY(`profile_id`), FOREIGN KEY(`profile_id`) REFERENCES `learner_profile`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
}
