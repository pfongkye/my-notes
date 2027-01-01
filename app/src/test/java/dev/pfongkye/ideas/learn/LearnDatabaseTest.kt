package dev.pfongkye.ideas.learn

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.CaptureEntity
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.Settings
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnProfiles
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnSecrets
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import dev.pfongkye.ideas.modules.AppModule
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun count(db: androidx.room.RoomDatabase, table: String): Int =
        db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    /** R22.2: deleting all Learn data empties `learn.db` and leaves `IdeasDatabase`, the module switches and the Notes keys alone. */
    @Test
    fun deleteAllLeavesTheOtherModulesUntouched() = runBlocking {
        val ideas = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        val fx = LearnFixture()
        try {
            ideas.captureDao().insertCapture(CaptureEntity("cap", CaptureType.VOICE, 1, 1, CaptureStatus.PROCESSING, null))
            val settings = Settings(context)
            settings.setModuleEnabled(AppModule.EXPENSES.id, true)
            settings.setModuleEnabled(AppModule.LEARN.id, true)
            val notes = InMemorySecretStore(mapOf(Provider.GEMINI to "notes-key"))
            val learnSecrets = LearnSecrets(notes)
            learnSecrets.set(Provider.OPENROUTER, "learn-key")
            fx.profiles.create("A", LearnerKind.ADULT, "", ContentLanguage.FR)
            fx.profiles.create("B", LearnerKind.CHILD, "", ContentLanguage.FR)
            assertEquals(2, count(fx.db, "learner_profile"))
            assertTrue(count(fx.db, "learn_settings") > 0)

            fx.profiles.deleteAll()

            assertEquals(0, count(fx.db, "learner_profile"))
            assertEquals(0, count(fx.db, "learn_settings"))
            assertEquals(1, count(ideas, "capture"))
            assertEquals(setOf(AppModule.EXPENSES.id, AppModule.LEARN.id), settings.enabledModuleIds)
            assertEquals("notes-key", notes.get(Provider.GEMINI))
            // Keys are not Learn rows: they stay until the user removes them.
            assertEquals("learn-key", learnSecrets.get(Provider.OPENROUTER))
        } finally {
            fx.close()
            ideas.close()
        }
    }

    @Test
    fun learnAndIdeasUseDifferentDatabaseFiles() {
        assertEquals("learn.db", LearnDatabase.FILE_NAME)
        assertTrue(LearnDatabase.FILE_NAME != "ideas.db")
    }

    /** Rows written to a real file are still there after the database is closed and opened again with the migration list. */
    @Test
    fun dataSurvivesReopeningTheFile() = runBlocking {
        val file = File(context.cacheDir, "learn-reopen.db").apply { delete() }
        fun open() = Room.databaseBuilder(context, LearnDatabase::class.java, file.path)
            .addMigrations(*LearnDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        val first = open()
        val id = LearnProfiles(first, LearnSettingsStore(first.dao())).create("Ana", LearnerKind.ADULT, "L2", ContentLanguage.EN)!!.id
        first.close()
        val second = open()
        try {
            assertEquals("Ana", LearnProfiles(second, LearnSettingsStore(second.dao())).get(id)!!.name)
            assertTrue(second.dao().settings(id).isNotEmpty())
        } finally {
            second.close()
            file.delete()
        }
    }

    private fun schema(version: Int): JSONObject {
        val ideasDir = File(System.getProperty("roomSchemaDir")!!)
        val file = File(ideasDir.parentFile, "dev.pfongkye.ideas.learn.data.LearnDatabase/$version.json")
        return JSONObject(file.readText()).getJSONObject("database")
    }

    /** R22.3: a schema file exists for every version and a migration for every step after the first. */
    @Test
    fun schemaIsExportedForEveryVersionWithAMigrationPerStep() {
        for (version in 1..LearnDatabase.VERSION) assertEquals(version, schema(version).getInt("version"))
        val steps = LearnDatabase.MIGRATIONS.map { it.startVersion to it.endVersion }
        for (from in 1 until LearnDatabase.VERSION) {
            assertTrue("no migration from $from", steps.any { it.first == from })
        }
    }

    @Test
    fun theExportedSchemaHasTheTwoTablesWithProfileId() {
        val entities = schema(1).getJSONArray("entities")
        val tables = (0 until entities.length()).associate { entities.getJSONObject(it).getString("tableName") to entities.getJSONObject(it) }
        assertEquals(setOf("learner_profile", "learn_settings"), tables.keys)
        val columns = tables.getValue("learn_settings").getJSONArray("fields").let { f -> (0 until f.length()).map { f.getJSONObject(it).getString("columnName") } }
        assertTrue("profile_id" in columns)
        assertEquals(1, tables.getValue("learn_settings").getJSONArray("foreignKeys").length())
    }
}
