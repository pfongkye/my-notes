package dev.pfongkye.ideas.learn.study

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.profile.LearnProfiles
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a real version 1 `learn.db` from the exported schema, fills it, then opens it with the current class. Room runs
 * `LearnMigration1To2` and validates the result against the version 2 schema, so a wrong migration fails here (R22.3).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnMigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun schemaFile(version: Int) =
        File(File(System.getProperty("roomSchemaDir")!!).parentFile, "dev.pfongkye.ideas.learn.data.LearnDatabase/$version.json")

    private fun createV1(file: File) {
        val schema = JSONObject(schemaFile(1).readText()).getJSONObject("database")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val e = entities.getJSONObject(i)
                db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName")))
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.execSQL("INSERT INTO learner_profile (id, name, avatar, kind, level, content_language, created_at) VALUES ('p1', 'Ana', 'BLUE', 'ADULT', 'L2', 'EN', 5)")
            db.execSQL("INSERT INTO learner_profile (id, name, avatar, kind, level, content_language, created_at) VALUES ('p2', 'Leo', 'RED', 'CHILD', 'CM2', 'FR', 6)")
            db.execSQL("INSERT INTO learn_settings (profile_id, `key`, value) VALUES ('p1', 'default.new_cards_per_day', '7')")
            db.version = 1
        }
    }

    private fun open(file: File) = Room.databaseBuilder(context, LearnDatabase::class.java, file.path)
        .addMigrations(*LearnDatabase.MIGRATIONS).allowMainThreadQueries().build()

    @Test
    fun migrate1To2KeepsProfilesAndSettingsAndAddsTheNewTables() = runBlocking {
        val file = context.getDatabasePath("learn-migration-v1.db").apply { parentFile!!.mkdirs(); delete() }
        createV1(file)
        val db = open(file)
        try {
            val profiles = LearnProfiles(db, LearnSettingsStore(db.dao()))
            assertEquals(listOf("Ana", "Leo"), profiles.list().map { it.name })
            assertEquals("7", db.dao().setting("p1", "default.new_cards_per_day"))

            val sqlite = db.openHelper.writableDatabase
            val tables = sqlite.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name NOT LIKE 'android_%'")
                .use { c -> generateSequence { if (c.moveToNext()) c.getString(0) else null }.toSet() }
            assertEquals(
                setOf(
                    "learner_profile", "learn_settings", "skill", "source", "card", "review_state", "review_log",
                    "xp_event", "quiz_attempt", "day_progress", "streak_state",
                ),
                tables,
            )

            // The new tables work on the migrated file, with their foreign keys.
            val repo = StudyRepository(db)
            val skill = repo.createSkill("p1", "Fractions", "en")!!
            val card = repo.createCard("p1", skill.id, CardType.SHORT, dev.pfongkye.ideas.learn.engine.DifficultyLevel.Recall, "Q", "A")!!
            assertEquals(skill.id, card.skillId)
            profiles.delete("p1")
            assertEquals(0, db.studyDao().skills("p1").size)
            assertEquals(listOf("Leo"), profiles.list().map { it.name })
        } finally {
            db.close()
            file.delete()
        }
    }

    @Test
    fun migrationIsRegisteredForTheStepAndVersion2IsExported() {
        assertEquals(2, LearnDatabase.VERSION)
        assertTrue(LearnDatabase.MIGRATIONS.any { it.startVersion == 1 && it.endVersion == 2 })
        assertTrue(schemaFile(2).exists())
        assertFalse(schemaFile(3).exists())
    }

    /** Every new table carries `profile_id`. */
    @Test
    fun everyNewTableHasAProfileId() {
        val entities = JSONObject(schemaFile(2).readText()).getJSONObject("database").getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            val fields = e.getJSONArray("fields")
            val names = (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
            assertTrue("${e.getString("tableName")} has no profile_id", "profile_id" in names || e.getString("tableName") == "learner_profile")
        }
    }
}
