package dev.pfongkye.ideas.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a real v1 database from the exported schema 1.json, fills it with rows, then opens it
 * with the current database class. Room runs the v1 to v2 auto-migration and validates the
 * result against the v2 schema, so a wrong migration fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun createV1Database(file: File) {
        val schema = JSONObject(File(System.getProperty("roomSchemaDir")!!, "1.json").readText()).getJSONObject("database")
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        db.use {
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                it.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                val indices = entity.optJSONArray("indices")
                for (j in 0 until (indices?.length() ?: 0)) {
                    it.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", entity.getString("tableName")))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) it.execSQL(setup.getString(i))
            it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'QUEUED', NULL)")
            it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'a.m4a', 1000, 10, 1, 2)")
            it.version = 1
        }
    }

    @Test
    fun migrate1To2_keepsCapturesAndMedia_andCreatesCardTables() = runBlocking {
        val file = context.getDatabasePath("migration-test.db").apply { parentFile!!.mkdirs() }
        createV1Database(file)

        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path).allowMainThreadQueries().build()
        try {
            // Opening runs the migration and Room's schema validation.
            val sqlite = db.openHelper.writableDatabase
            sqlite.query("SELECT id, status FROM capture").use {
                assertEquals(1, it.count)
                it.moveToFirst()
                assertEquals("c1", it.getString(0))
                assertEquals("QUEUED", it.getString(1))
            }
            sqlite.query("SELECT relativePath FROM media WHERE captureId = 'c1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("a.m4a", it.getString(0))
            }
            for (table in listOf("card", "card_capture", "tag", "card_tag", "question", "extraction")) {
                sqlite.query("SELECT COUNT(*) FROM $table").use {
                    it.moveToFirst()
                    assertEquals(table, 0, it.getInt(0))
                }
            }
            // The old capture is still readable through the DAO and can get a card.
            assertTrue(
                db.cardDao().insertDraftAsCard(
                    CardEntity("card1", "T", "S", "B", CardStatus.INBOX, 1, 1, "", "structure.v1"),
                    "c1", listOf("t"), emptyList(),
                ),
            )
            assertEquals(1, db.cardDao().observeCards().first().size)
        } finally {
            db.close()
        }
    }
}
