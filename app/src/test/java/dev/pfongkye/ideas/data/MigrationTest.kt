package dev.pfongkye.ideas.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.embedding.VectorCodec
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Builds a real v1 or v2 database from the exported schema, fills it with rows, then opens it
 * with the current database class. Room runs the auto-migrations and validates the result
 * against the current schema, so a wrong migration fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MigrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun createDatabase(file: File, version: Int, fill: (SQLiteDatabase) -> Unit) {
        val schema = JSONObject(File(System.getProperty("roomSchemaDir")!!, "$version.json").readText()).getJSONObject("database")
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
            fill(it)
            it.version = version
        }
    }

    private fun createV1Database(file: File) = createDatabase(file, 1) {
        it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'QUEUED', NULL)")
        it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'a.m4a', 1000, 10, 1, 2)")
    }

    /** A v2 database with a finished voice capture: media, transcript extraction, card, tag and question. */
    private fun createV2Database(file: File) = createDatabase(file, 2) {
        it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'DONE', NULL)")
        it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'media/c1/audio.m4a', 1000, 10, 1, 2)")
        it.execSQL("INSERT INTO extraction (id, captureId, mediaId, kind, text, provider, model, language, createdAt) VALUES ('e1', 'c1', 'm1', 'TRANSCRIPT', 'hello idea', 'GEMINI', 'm', 'en', 3)")
        it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card1', 'T', 'S', 'B', 'INBOX', 4, 5, 'title', 'structure.v1')")
        it.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES ('card1', 'c1')")
        it.execSQL("INSERT INTO tag (id, name) VALUES (1, 'solar')")
        it.execSQL("INSERT INTO card_tag (cardId, tagId) VALUES ('card1', 1)")
        it.execSQL("INSERT INTO question (id, cardId, text, resolved, position) VALUES ('q1', 'card1', 'Cost?', 0, 0)")
    }

    @Test
    fun migrate2To3_keepsExistingRows_andAllowsOneExtractionPerImage() = runBlocking {
        val file = context.getDatabasePath("migration-test-v2.db").apply { parentFile!!.mkdirs() }
        createV2Database(file)

        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val sqlite = db.openHelper.writableDatabase
            sqlite.query("SELECT type, status FROM capture WHERE id = 'c1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("VOICE", it.getString(0))
                assertEquals("DONE", it.getString(1))
            }
            sqlite.query("SELECT kind, relativePath, sizeBytes FROM media WHERE captureId = 'c1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("AUDIO", it.getString(0))
                assertEquals("media/c1/audio.m4a", it.getString(1))
                assertEquals(10, it.getInt(2))
            }
            sqlite.query("SELECT kind, text, mediaId, language FROM extraction WHERE captureId = 'c1'").use {
                assertEquals(1, it.count)
                it.moveToFirst()
                assertEquals("TRANSCRIPT", it.getString(0))
                assertEquals("hello idea", it.getString(1))
                assertEquals("m1", it.getString(2))
                assertEquals("en", it.getString(3))
            }
            val card = db.cardDao().observeCards().first().single()
            assertEquals("card1", card.card.id)
            assertEquals("structure.v1", card.card.promptVersion)
            assertEquals("title", card.card.userEditedFields)
            assertEquals(listOf("solar"), card.tags.map { it.name })
            assertEquals(listOf("Cost?"), card.questions.map { it.text })
            assertEquals("hello idea", db.cardDao().getExtraction("c1", ExtractionKind.TRANSCRIPT)?.text)

            // New in v3: several images per capture, one extraction per media file.
            val captureDao = db.captureDao()
            captureDao.attachMedia(
                "c1",
                listOf(
                    MediaEntity("m2", "c1", MediaKind.IMAGE, "media/c1/m2.jpg", null, 5, 6, 6),
                    MediaEntity("m3", "c1", MediaKind.IMAGE, "media/c1/m3.png", null, 5, 7, 7),
                ),
                now = 8,
            )
            assertEquals(CaptureType.MIXED, captureDao.getCapture("c1")?.type)
            assertEquals(listOf("m1", "m2", "m3"), captureDao.listMedia("c1").map { it.id })
            listOf("m2", "m3").forEachIndexed { i, mediaId ->
                db.cardDao().upsertExtraction(
                    ExtractionEntity("x$i", "c1", mediaId, ExtractionKind.OCR, "text $i", "GEMINI", "m", null, 9),
                )
            }
            assertEquals(3, db.cardDao().getExtractions("c1").size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate3To4_createsTheSearchIndex_andFillsItForExistingCards() = runBlocking {
        val file = context.getDatabasePath("migration-test-v3.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 3) {
            it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'DONE', NULL)")
            it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'a.m4a', 1000, 10, 1, 2)")
            it.execSQL("INSERT INTO extraction (id, captureId, mediaId, kind, text, provider, model, language, createdAt) VALUES ('e1', 'c1', 'm1', 'TRANSCRIPT', 'la synchronisation', 'GEMINI', 'm', 'en', 3)")
            it.execSQL("INSERT INTO extraction (id, captureId, mediaId, kind, text, provider, model, language, createdAt) VALUES ('e2', 'c1', 'm1', 'OCR_PREVIOUS', 'ancienne lecture', 'GEMINI', 'm', 'en', 3)")
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card1', 'Réunion à l''école', 'S', '**gras** texte', 'INBOX', 4, 5, '', 'v')")
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card2', 'Sans capture', 'S', 'B', 'KEPT', 6, 6, '', 'v')")
            it.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES ('card1', 'c1')")
            it.execSQL("INSERT INTO tag (id, name) VALUES (1, 'solaire')")
            it.execSQL("INSERT INTO card_tag (cardId, tagId) VALUES ('card1', 1)")
            it.execSQL("INSERT INTO question (id, cardId, text, resolved, position) VALUES ('q1', 'card1', 'Quel coût ?', 0, 0)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val search = SearchRepository(db, db.searchDao())
            assertEquals(listOf("card1"), search.search("ecole").map { it.cardId })
            assertEquals(listOf("card1"), search.search("synchro").map { it.cardId })
            assertEquals(listOf("card1"), search.search("gras").map { it.cardId })
            assertEquals(listOf("card1"), search.search("solaire").map { it.cardId })
            assertEquals(listOf("card1"), search.search("cout").map { it.cardId })
            // A previous reading stays searchable until the new one replaces it.
            assertEquals(listOf("card1"), search.search("ancienne").map { it.cardId })
            assertEquals(listOf("card2"), search.search("sans").map { it.cardId })
            assertTrue(SearchIndexSql.isConsistent(db.openHelper.writableDatabase))
            assertTrue(SearchIndexSql.matchesCards(db.openHelper.writableDatabase))
            // The rows that were there are untouched.
            assertEquals("Réunion à l'école", db.cardDao().getCard("card1")?.title)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate1To2_keepsCapturesAndMedia_andCreatesCardTables() = runBlocking {
        val file = context.getDatabasePath("migration-test.db").apply { parentFile!!.mkdirs() }
        createV1Database(file)

        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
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

    @Test
    fun migrate4To5_keepsEveryRow_andAddsTheEmptyVectorAndLinkTables() = runBlocking {
        val file = context.getDatabasePath("migration-test-v4.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 4) {
            it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'DONE', NULL)")
            it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'a.m4a', 1000, 10, 1, 2)")
            it.execSQL("INSERT INTO extraction (id, captureId, mediaId, kind, text, provider, model, language, createdAt) VALUES ('e1', 'c1', 'm1', 'TRANSCRIPT', 'la synchronisation', 'GEMINI', 'm', 'en', 3)")
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card1', 'Réunion', 'S', 'B', 'INBOX', 4, 5, 'title', 'v')")
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card2', 'Autre', 'S', 'B', 'KEPT', 6, 6, '', 'v')")
            it.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES ('card1', 'c1')")
            it.execSQL("INSERT INTO tag (id, name) VALUES (1, 'solaire')")
            it.execSQL("INSERT INTO card_tag (cardId, tagId) VALUES ('card1', 1)")
            it.execSQL("INSERT INTO question (id, cardId, text, resolved, position) VALUES ('q1', 'card1', 'Quel coût ?', 0, 0)")
            it.execSQL("INSERT INTO search_index (cardId, title, tags, summary, body, questions, transcript, imageText, diagram) VALUES ('card1', 'reunion', 'solaire', 's', 'b', 'quel cout', 'la synchronisation', '', '')")
            it.execSQL("INSERT INTO search_index (cardId, title, tags, summary, body, questions, transcript, imageText, diagram) VALUES ('card2', 'autre', '', 's', 'b', '', '', '', '')")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Opening runs the migration and Room checks the tables against the version 5 schema.
            val sqlite = db.openHelper.writableDatabase
            // Nothing that was there is lost or changed.
            assertEquals("Réunion", db.cardDao().getCard("card1")?.title)
            assertEquals("title", db.cardDao().getCard("card1")?.userEditedFields)
            assertEquals("la synchronisation", db.cardDao().getExtraction("c1", ExtractionKind.TRANSCRIPT)?.text)
            assertEquals(listOf("Quel coût ?"), db.cardDao().questionsOf("card1").map { it.text })
            assertEquals(listOf("card1"), SearchRepository(db, db.searchDao()).search("solaire").map { it.cardId })
            assertTrue(SearchIndexSql.isConsistent(sqlite))
            // The new tables start empty and every card is waiting for a vector.
            assertEquals(0, db.embeddingDao().countDone("m"))
            assertEquals(2, db.embeddingDao().countMissing("m"))
            assertTrue(db.linkDao().withState(LinkState.SUGGESTED).isEmpty())

            // They work: a vector, a link, the unique pair, and the cascade when a card is deleted.
            db.embeddingDao().putAll(listOf(EmbeddingEntity("card1", "m", 2, ByteArray(8), "h", 9)))
            assertEquals(1, db.embeddingDao().countDone("m"))
            assertTrue(db.linkDao().insert(LinkEntity(fromCardId = "card1", toCardId = "card2", kind = LinkKind.RELATED, state = LinkState.SUGGESTED)) > 0)
            assertEquals(-1L, db.linkDao().insert(LinkEntity(fromCardId = "card1", toCardId = "card2", kind = LinkKind.RELATED, state = LinkState.ACCEPTED)))
            assertEquals(1, db.linkDao().linksOf("card2").size)
            db.cardDao().deleteCard("card1")
            assertEquals(0, db.embeddingDao().countDone("m"))
            assertTrue(db.linkDao().linksOf("card2").isEmpty())
            assertEquals(1, db.embeddingDao().countCards())
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate5To6_keepsEveryRow_andAddsTheEmptyExpenseTables() = runBlocking {
        val file = context.getDatabasePath("migration-test-v5.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 5) {
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card1', 'Réunion', 'S', 'B', 'INBOX', 4, 5, 'title', 'v')")
            it.execSQL("INSERT INTO tag (id, name) VALUES (1, 'solaire')")
            it.execSQL("INSERT INTO card_tag (cardId, tagId) VALUES ('card1', 1)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Opening runs the migration and Room checks the tables against the version 6 schema.
            assertEquals("Réunion", db.cardDao().getCard("card1")?.title)
            val dao = db.expenseDao()
            // Nothing is seeded by the migration.
            assertEquals(0, dao.categoryCount())
            assertEquals(0, dao.expenseCount())
            val category = dao.insertCategory(ExpenseCategoryEntity(name = "Water", iconKey = "water", color = 1, sort = 0, builtin = true))
            dao.upsertExpense(ExpenseEntity(amountMinor = 150, currency = "EUR", categoryId = category, title = "Water", dateDay = 20000, createdAt = 1))
            assertEquals(150, dao.sumRange(19990, 20010))
            val budget = dao.insertBudget(BudgetEntity(categoryId = category, month = null, limitMinor = 1000))
            assertEquals(80, dao.budgets().single().warnPercent)
            dao.putAlertState(BudgetAlertStateEntity(budget, "2024-10", 1))
            // Deleting a category keeps its expenses and drops its budget.
            dao.clearCategories()
            assertEquals(1, dao.expenseCount())
            assertTrue(dao.budgets().isEmpty())
            assertEquals(null, dao.expense(1)?.categoryId)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate7To8_archivesWaterKeepingItsLabel_andKeysTheOtherDefaults() = runBlocking {
        val file = context.getDatabasePath("migration-test-v7.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 7) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (1, 'Food', 'restaurant', 1, 0, 1)")
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (2, 'Water', 'water', 2, 1, 1)")
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (3, 'Pets', 'tag', 3, 2, 0)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 150, 'EUR', 2, 'Evian', '', 20000, 'TEXT', 1, 1)")
            it.execSQL("INSERT INTO budget (id, category_id, month, limit_minor, warn_percent) VALUES (1, 2, NULL, 1000, 80)")
            it.execSQL("INSERT INTO budget (id, category_id, month, limit_minor, warn_percent) VALUES (2, 1, NULL, 2000, 80)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val dao = db.expenseDao()
            val byId = dao.categories().associateBy { it.id }
            assertEquals(3, byId.size)
            assertEquals("Food", byId.getValue(1).key)
            assertEquals(false, byId.getValue(1).archived)
            // Water stays a default row (its translated label is kept) but is archived.
            assertEquals("Water", byId.getValue(2).key)
            assertEquals(true, byId.getValue(2).builtin)
            assertEquals(true, byId.getValue(2).archived)
            assertEquals(null, byId.getValue(3).key)
            assertEquals(false, byId.getValue(3).archived)
            assertEquals(listOf(1L, 3L), dao.activeCategories().map { it.id })
            // The expense keeps its category. Only the budget of the archived category is gone.
            assertEquals(2L, dao.expense(1)?.categoryId)
            assertEquals(listOf(1L), dao.budgets().map { it.categoryId })
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate8To9_addsTheLineTables_withoutTouchingExpenses() = runBlocking {
        val file = context.getDatabasePath("migration-test-v8.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 8) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin, `key`, archived) VALUES (1, 'Food', 'restaurant', 1, 0, 1, 'Food', 0)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 14944, 'EUR', 1, 'Intermarche', '', 20000, 'RECEIPT', 1, 1)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val dao = db.expenseDao()
            assertEquals(14944L, dao.expense(1)?.amountMinor)
            assertTrue(dao.receiptLines(1).isEmpty())
            dao.insertReceiptLines(listOf(ReceiptLineEntity(expenseId = 1, position = 0, name = "KIWI", quantityMilli = 6000, unit = null, unitPriceMinor = 50, totalMinor = 300)))
            assertEquals(listOf("KIWI"), dao.receiptLines(1).map { it.name })
            // The lines go with their expense.
            dao.deleteExpense(dao.expense(1)!!)
            assertTrue(dao.receiptLines(1).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate9To10_makesOneProductPerNormalisedName_andLinksTheLines() = runBlocking {
        val file = context.getDatabasePath("migration-test-v9.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 9) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin, `key`, archived) VALUES (1, 'Food', 'restaurant', 1, 0, 1, 'Food', 0)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 900, 'EUR', 1, 'Shop', '', 20000, 'RECEIPT', 1, 1)")
            val cols = "expense_id, position, name, quantity_milli, unit, unit_price_minor, total_minor, discount_minor, discount_percent"
            it.execSQL("INSERT INTO receipt_line ($cols) VALUES (1, 0, 'GALBANI MASCARPONE 2', 1000, NULL, 300, 300, 0, NULL)")
            it.execSQL("INSERT INTO receipt_line ($cols) VALUES (1, 1, 'Galbani Mascarpone 500g', 1000, NULL, 310, 310, 10, NULL)")
            it.execSQL("INSERT INTO receipt_line ($cols) VALUES (1, 2, 'LIME VRAC (kg)', 80, 'kg', 4000, 320, 0, NULL)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val dao = db.expenseDao()
            val products = dao.products()
            assertEquals(listOf("GALBANI MASCARPONE 2", "LIME VRAC (kg)"), products.map { it.displayName })
            assertEquals(listOf("galbani mascarpone", "lime vrac"), products.map { it.normalisedKey })
            val lines = dao.receiptLines(1)
            assertEquals(lines[0].productId, lines[1].productId)
            assertTrue(lines[0].productId != lines[2].productId)
            assertEquals(products[0].id, dao.aliasTarget("galbani mascarpone"))
            assertEquals(900L, dao.expense(1)?.amountMinor)
            // Deleting the expense empties the aggregates.
            dao.deleteExpense(dao.expense(1)!!)
            assertTrue(dao.productMonths(0, 100000).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate10To11_keepsEveryCard_defaultsToIdea_andAddsTheEmptyChecklistTable() = runBlocking {
        val file = context.getDatabasePath("migration-test-v10.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 10) {
            it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('cap', 'VOICE', 1, 2, 'DONE', NULL)")
            it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('c1', 'T', 'S', 'B', 'KEPT', 4, 5, 'title', 'structure.v2')")
            it.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES ('c1', 'cap')")
            it.execSQL("INSERT INTO question (id, cardId, text, resolved, position) VALUES ('q1', 'c1', 'Why?', 0, 0)")
            it.execSQL("INSERT INTO tag (id, name) VALUES (1, 'sync')")
            it.execSQL("INSERT INTO card_tag (cardId, tagId) VALUES ('c1', 1)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 11.json when it opens the database.
            val raw = db.openHelper.writableDatabase
            raw.query("SELECT kind, eventStartAt, eventEndAt, eventAllDay FROM card WHERE id = 'c1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("IDEA", it.getString(0))
                assertTrue(it.isNull(1))
                assertTrue(it.isNull(2))
                assertEquals(0, it.getInt(3))
            }
            raw.query("SELECT requestedKind FROM capture WHERE id = 'cap'").use {
                assertTrue(it.moveToFirst())
                assertEquals("IDEA", it.getString(0))
            }
            raw.query("SELECT COUNT(*) FROM card_task").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            val card = db.cardDao().observeCard("c1").first()!!
            assertEquals(CardKind.IDEA, card.card.kind)
            assertEquals(CardStatus.KEPT, card.card.status)
            assertEquals("title", card.card.userEditedFields)
            assertEquals(listOf("Why?"), card.questions.map { it.text })
            assertEquals(listOf("sync"), card.tags.map { it.name })
            assertTrue(card.tasks.isEmpty())
            assertEquals(CardKind.IDEA, db.captureDao().getCapture("cap")!!.requestedKind)
        } finally {
            db.close()
        }
    }
    @Test
    fun migrate11To12_addsTheEmptyBankTable_andKeepsExpenses() = runBlocking {
        val file = context.getDatabasePath("migration-test-v11.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 11) {
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, receipt_path, barcode, quantity, created_at) VALUES (1, 1250, 'EUR', NULL, 'Carrefour', '', 20000, 'TEXT', NULL, NULL, 1, 5)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 12.json when it opens the database.
            val raw = db.openHelper.writableDatabase
            raw.query("SELECT COUNT(*) FROM bank_transaction").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            assertEquals(1250L, db.expenseDao().expense(1)?.amountMinor)
            val bank = db.bankDao()
            bank.insert(BankTransactionEntity(accountRef = "r", extKey = "T1", fingerprint = "f", status = "BOOK", amountMinor = 1250, currency = "EUR", dateDay = 20000, label = "Carrefour", matchExpenseId = 1, createdAt = 1, updatedAt = 1))
            assertEquals(1, bank.drafts().size)
            assertEquals(1L, bank.drafts().single().matchExpenseId)
            // Deleting the expense keeps the movement and clears the pointer.
            db.expenseDao().deleteExpense(db.expenseDao().expense(1)!!)
            assertEquals(null, bank.drafts().single().matchExpenseId)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate12To13_addsTheEmptyMerchantTable_andKeepsExpenses() = runBlocking {
        val file = context.getDatabasePath("migration-test-v12.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 12) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin, `key`, archived) VALUES (1, 'Food', 'food', 0, 0, 1, 'Food', 0)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, receipt_path, barcode, quantity, created_at) VALUES (1, 1250, 'EUR', 1, 'Carrefour', '', 20000, 'TEXT', NULL, NULL, 1, 5)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 13.json when it opens the database.
            db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM merchant_category").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            assertEquals(1L, db.expenseDao().expense(1)?.categoryId)
            val dao = db.expenseDao()
            dao.putMerchantCategory(MerchantCategoryEntity("carrefour", 1, kept = false, updated = 7))
            assertEquals(1L, dao.merchantCategory("carrefour")?.categoryId)
            // The row goes with its category.
            dao.clearExpenses()
            dao.clearCategories()
            assertEquals(null, dao.merchantCategory("carrefour"))
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate13To14_addsTheEmptyExpenseEmbeddingTable_andKeepsExpenses() = runBlocking {
        val file = context.getDatabasePath("migration-test-v13.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 13) {
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, receipt_path, barcode, quantity, created_at) VALUES (1, 1250, 'EUR', NULL, 'Carrefour', '', 20000, 'TEXT', NULL, NULL, 1, 5)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 14.json when it opens the database.
            db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM expense_embedding").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            assertEquals(1250L, db.expenseDao().expense(1)?.amountMinor)
            val dao = db.expenseEmbeddingDao()
            dao.putAll(listOf(ExpenseEmbeddingEntity(EmbeddingKind.EXPENSE, 1, "device|m", 2, VectorCodec.encode(floatArrayOf(1f, 0f))!!, "h", 1)))
            assertEquals(listOf("EXPENSE:1"), dao.vectors("device|m").map { it.cardId })
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate14To15_givesEveryExpenseOneSyncRecord_andCreatesTheTriggers() = runBlocking {
        val file = context.getDatabasePath("migration-test-v14.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 14) {
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, receipt_path, barcode, quantity, created_at) VALUES (1, 1250, 'EUR', NULL, 'Carrefour', '', 20000, 'TEXT', NULL, NULL, 1, 500)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, receipt_path, barcode, quantity, created_at) VALUES (2, 300, 'EUR', NULL, 'Bakery', '', 20001, 'TEXT', NULL, NULL, 1, 600)")
            it.execSQL("INSERT INTO receipt_line (id, expense_id, position, name, quantity_milli, unit, unit_price_minor, total_minor, discount_minor, discount_percent, product_id) VALUES (1, 1, 0, 'Milk', 1000, NULL, 100, 100, 0, NULL, NULL)")
            it.execSQL("INSERT INTO receipt_line (id, expense_id, position, name, quantity_milli, unit, unit_price_minor, total_minor, discount_minor, discount_percent, product_id) VALUES (2, 1, 1, 'Bread', 1000, NULL, 200, 200, 0, NULL, NULL)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 15.json when it opens the database.
            val sqlite = db.openHelper.writableDatabase
            val records = db.syncDao().records().sortedBy { it.expenseId }
            assertEquals(listOf(1L, 2L), records.map { it.expenseId })
            assertEquals(2, records.map { it.syncId }.distinct().size)
            assertTrue(records.all { Regex("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}").matches(it.syncId) })
            assertEquals(listOf(500L, 600L), records.map { it.dirtyAt })
            assertTrue(records.all { it.hlc == "" && !it.deleted && !it.held && it.seq == 0L && it.fromPeer == null })
            assertEquals(0, db.syncDao().guard())
            val meta = db.syncDao().meta()!!
            assertEquals(0L, meta.seq)
            assertEquals("", meta.deviceId)
            assertTrue(meta.epoch.isNotEmpty())
            // Existing data is untouched, lines included.
            assertEquals(2, db.expenseDao().receiptLines(1).size)
            assertEquals(1250L, db.expenseDao().expense(1)?.amountMinor)
            // The migration created the triggers (no callback here): a new expense gets a record.
            sqlite.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'trigger' AND name LIKE 'sync_%'").use {
                assertTrue(it.moveToFirst())
                assertEquals(dev.pfongkye.ideas.sync.SyncTriggers.STATEMENTS.size, it.getInt(0))
            }
            db.expenseDao().upsertExpense(ExpenseEntity(amountMinor = 5, currency = "EUR", categoryId = null, title = "New", dateDay = 1, createdAt = 1))
            assertEquals(3, db.syncDao().records().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate14To15_withNoExpenses_seedsTheSingletonRowsOnly() = runBlocking {
        val file = context.getDatabasePath("migration-test-v14-empty.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 14) {}
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).addCallback(dev.pfongkye.ideas.sync.SyncTriggers.callback).allowMainThreadQueries().build()
        try {
            assertEquals(0, db.syncDao().records().size)
            assertEquals(0, db.syncDao().guard())
            assertEquals(1, db.syncDao().meta()!!.id)
            // The callback after the migration did not duplicate anything.
            db.openHelper.writableDatabase.query("SELECT COUNT(*) FROM sync_meta").use {
                it.moveToFirst()
                assertEquals(1, it.getInt(0))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun migrate15To16_keepsPendingReceipts_andAddsTheHashColumnAndTable() = runBlocking {
        val file = context.getDatabasePath("migration-test-v15.db").apply { parentFile!!.mkdirs() }
        createDatabase(file, 15) {
            it.execSQL("INSERT INTO pending_receipt (id, receipt_path, state, problem, amount_minor, title, category_id, category_key, date_day, quantity, created_at, updated_at) VALUES ('p1', 'a.jpg', 'DONE', NULL, 1250, 'Shop', NULL, NULL, 20000, 1, 5, 6)")
        }
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, file.path)
            .addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            // Room validates the migrated schema against 16.json when it opens the database.
            db.openHelper.writableDatabase
            val row = db.expenseDao().pendingReceipt("p1")!!
            assertEquals(1250L, row.amountMinor)
            assertEquals("Shop", row.title)
            assertNull(row.contentHash)
            db.expenseDao().putPendingReceipt(row.copy(contentHash = "abc"))
            assertEquals(1, db.expenseDao().pendingWithHash("abc"))
            // The new table is usable and ignores a second insert of the same hash.
            db.expenseDao().rememberImportedHash(ImportedReceiptHashEntity("abc", 1))
            db.expenseDao().rememberImportedHash(ImportedReceiptHashEntity("abc", 2))
            assertEquals(1, db.expenseDao().importedHashCount("abc"))
            assertEquals(0, db.expenseDao().importedHashCount("other"))
            // Part 3: the draft gains the payment and shop columns, and expense_receipt_info exists (cascade, bank link).
            assertNull(row.payCardMinor)
            db.expenseDao().putPendingReceipt(row.copy(payCardMinor = 900, payVoucherMinor = 350, storeTown = "Exempleville", receiptMinute = 767))
            assertEquals(350L, db.expenseDao().pendingReceipt("p1")!!.payVoucherMinor)
            val expense = ExpenseEntity(amountMinor = 900, currency = "EUR", categoryId = null, title = "Shop", dateDay = 20000, createdAt = 1)
            val expenseId = db.expenseDao().upsertExpense(expense)
            db.expenseDao().putReceiptInfo(ExpenseReceiptInfoEntity(expenseId = expenseId, contentHash = "abc", payCardMinor = 900))
            assertEquals(1, db.expenseDao().receiptInfoWithHash("abc"))
            db.expenseDao().deleteExpense(expense.copy(id = expenseId))
            assertNull(db.expenseDao().receiptInfo(expenseId))
            // Part 4: the rejection table exists, ignores a second insert and goes with its bank movement (cascade).
            val txId = db.bankDao().insert(BankTransactionEntity(accountRef = "a", fingerprint = "f", status = "BOOK", amountMinor = 100, currency = "EUR", dateDay = 20000, label = "SHOP", createdAt = 1, updatedAt = 1))
            db.bankDao().rejectLink(ReceiptLinkRejectionEntity("abc", txId))
            db.bankDao().rejectLink(ReceiptLinkRejectionEntity("abc", txId))
            assertEquals(1, db.bankDao().linkRejections().size)
            db.bankDao().clear()
            assertEquals(0, db.bankDao().linkRejections().size)
        } finally {
            db.close()
        }
    }
}
