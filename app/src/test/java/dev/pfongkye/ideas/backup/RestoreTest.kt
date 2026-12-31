package dev.pfongkye.ideas.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RestoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var lib: Library
    private lateinit var zip: File

    @Before
    fun setUp() {
        lib = Library(context, tmp.newFolder("app"))
        lib.fill()
        val dir = tmp.newFolder("dest")
        val result = BackupEngine(lib.source()).run(DirectoryBackupDestination(dir), now = 1741064767000L)
        zip = File(dir, result.name)
    }

    private fun validate(f: File = zip) = RestoreValidator(appSchemaVersion = 3).validate(f)

    private fun assertRejected(expected: RejectReason, f: File) {
        val r = validate(f)
        assertTrue("$r", r is ValidationResult.Rejected && r.reason == expected)
    }

    private fun manifestOf(f: File) = BackupManifest.parse(String(zipEntries(f).getValue("manifest.json")))!!

    @Test
    fun validBackup_isAccepted() {
        assertTrue(validate() is ValidationResult.Valid)
    }

    @Test
    fun corruptedEntry_isRejected() {
        val bad = tmp.newFile("bad.zip")
        rewriteZip(zip, bad) { n, b -> if (n == "files/media/c1/audio.m4a") b.copyOf().also { it[0] = (it[0] + 1).toByte() } else b }
        assertRejected(RejectReason.HASH_MISMATCH, bad)
    }

    @Test
    fun truncatedAndMissingEntries_areRejected() {
        val short = tmp.newFile("short.zip")
        rewriteZip(zip, short) { n, b -> if (n == "files/media/c1/audio.m4a") b.copyOf(3) else b }
        assertRejected(RejectReason.SIZE_MISMATCH, short)
        val missing = tmp.newFile("missing.zip")
        rewriteZip(zip, missing) { n, b -> if (n == "files/media/c1/audio.m4a") null else b }
        assertRejected(RejectReason.FILE_MISSING, missing)
        val noDb = tmp.newFile("nodb.zip")
        val m = manifestOf(zip)
        rewriteZip(zip, noDb) { n, b ->
            when (n) {
                "database/ideas.db" -> null
                "manifest.json" -> m.copy(files = m.files.filter { it.path != "database/ideas.db" }).toJson().toByteArray()
                else -> b
            }
        }
        assertRejected(RejectReason.DATABASE_MISSING, noDb)
    }

    @Test
    fun zipSlipAndAbsolutePaths_areRejected() {
        for (name in listOf("../evil.txt", "files/media/../../evil.txt", "/abs/evil.txt", "files\\media\\x", "files/media/c1/../../../x")) {
            val bad = tmp.newFile("slip-${name.hashCode()}.zip")
            rewriteZip(zip, bad, extra = mapOf(name to byteArrayOf(1)))
            assertRejected(RejectReason.UNSAFE_PATH, bad)
        }
        // Also when the manifest itself lists the bad path.
        val m = manifestOf(zip)
        val listed = tmp.newFile("listed.zip")
        rewriteZip(zip, listed) { n, b ->
            if (n == "manifest.json") m.copy(files = m.files + ManifestFile("files/media/../../x", 1, "00")).toJson().toByteArray() else b
        }
        assertRejected(RejectReason.UNSAFE_PATH, listed)
    }

    @Test
    fun entryOutsideAllowedFolders_isRejected() {
        for (name in listOf("noBackupFilesDir/models/m.bin", "shared_prefs/secrets.xml", "cache/x")) {
            val bad = tmp.newFile("unexpected-${name.hashCode()}.zip")
            rewriteZip(zip, bad, extra = mapOf(name to byteArrayOf(1)))
            assertRejected(RejectReason.UNEXPECTED_ENTRY, bad)
        }
        val unlisted = tmp.newFile("unlisted.zip")
        rewriteZip(zip, unlisted, extra = mapOf("files/media/c1/not-in-manifest.jpg" to byteArrayOf(1)))
        assertRejected(RejectReason.UNEXPECTED_ENTRY, unlisted)
    }

    @Test
    fun manifestProblems_areRejected() {
        val none = tmp.newFile("nomanifest.zip")
        rewriteZip(zip, none) { n, b -> if (n == "manifest.json") null else b }
        assertRejected(RejectReason.MANIFEST_MISSING, none)
        val garbage = tmp.newFile("garbage.zip")
        rewriteZip(zip, garbage) { n, b -> if (n == "manifest.json") "nope".toByteArray() else b }
        assertRejected(RejectReason.MANIFEST_UNREADABLE, garbage)
        val format = tmp.newFile("format.zip")
        rewriteZip(zip, format) { n, b -> if (n == "manifest.json") manifestOf(zip).copy(formatVersion = 99).toJson().toByteArray() else b }
        assertRejected(RejectReason.UNKNOWN_FORMAT, format)
        val notZip = tmp.newFile("not.zip").apply { writeText("hello") }
        assertRejected(RejectReason.NOT_A_BACKUP, notZip)
    }

    @Test
    fun sizeCap_isEnforced() {
        val r = RestoreValidator(appSchemaVersion = 3, maxTotalBytes = 10).validate(zip)
        assertTrue("$r", r is ValidationResult.Rejected && r.reason == RejectReason.TOO_LARGE)
    }

    private class FakeFlag : dev.pfongkye.ideas.sync.SyncRestoreFlag {
        var requested = false

        override fun request() {
            requested = true
        }

        override fun isRequested() = requested

        override fun clear() {
            requested = false
        }
    }

    @Test
    fun aSuccessfulRestore_asksHouseholdSyncForANewEpoch() {
        val flag = FakeFlag()
        val result = RestoreApplier(lib.targets(syncRestoreFlag = flag)).apply(zip, now = 99)
        assertTrue("$result", result is RestoreResult.Success)
        assertTrue(flag.requested)
    }

    @Test
    fun aRejectedRestore_doesNotTouchTheEpochFlag() {
        val flag = FakeFlag()
        val bad = tmp.newFile("bad-flag.zip")
        rewriteZip(zip, bad) { n, b -> if (n == "files/media/c1/audio.m4a") b.copyOf().also { it[0] = (it[0] + 1).toByte() } else b }
        val result = RestoreApplier(lib.targets(syncRestoreFlag = flag)).apply(bad, now = 99)
        assertTrue("$result", result is RestoreResult.Rejected)
        assertFalse(flag.requested)
    }

    @Test
    fun schemaDecision_newerRefused_olderAccepted() {
        assertEquals(SchemaDecision.NEWER_REFUSED, SchemaCompatibility.decide(4, 3))
        assertEquals(SchemaDecision.OLDER_MIGRATES, SchemaCompatibility.decide(2, 3))
        assertEquals(SchemaDecision.CURRENT, SchemaCompatibility.decide(3, 3))
        val newer = tmp.newFile("newer.zip")
        rewriteZip(zip, newer) { n, b -> if (n == "manifest.json") manifestOf(zip).copy(schemaVersion = 4).toJson().toByteArray() else b }
        assertRejected(RejectReason.NEWER_SCHEMA, newer)
        val older = tmp.newFile("older.zip")
        rewriteZip(zip, older) { n, b -> if (n == "manifest.json") manifestOf(zip).copy(schemaVersion = 2).toJson().toByteArray() else b }
        assertTrue(validate(older) is ValidationResult.Valid)
    }

    @Test
    fun restore_replacesLibrary_keepsSafetyCopy_andLeavesSecretsAlone() {
        val original = lib.dataTree()
        // Change the library after the backup.
        File(lib.mediaDir, "c1/audio.m4a").writeText("changed")
        File(lib.mediaDir, "c2/new.jpg").apply { parentFile!!.mkdirs() }.writeText("new")
        File(lib.receiptsDir, "7.jpg").writeText("changed receipt")
        File(lib.receiptsDir, "8.jpg").writeText("new receipt")
        File(lib.pdfDir, "doc-1/original.pdf").delete()
        lib.prefs.edit().putBoolean("on_device_only", false).putString("ai_provider_structuring", "OPENAI").commit()
        var closed = 0

        val result = RestoreApplier(lib.targets(closeDatabase = { closed++ })).apply(zip, now = 99)

        assertTrue("$result", result is RestoreResult.Success)
        assertEquals(1, closed)
        assertEquals(original.filterKeys { it != "db" }, lib.dataTree().filterKeys { it != "db" })
        assertTrue(lib.prefs.getBoolean("on_device_only", false))
        // The cloud provider choice is not part of a backup: the phone keeps its own.
        assertEquals("OPENAI", lib.prefs.getString("ai_provider_structuring", null))
        assertEquals(Library.SECRET_VALUE, lib.secrets.getString("key_gemini", null))
        assertEquals("/data/models/x", lib.prefs.getString("ondevice_loading_model", null))
        assertEquals(ManifestCounts(1, 1, 1), DatabaseSnapshot.counts(lib.dbFile))
        // The safety folder holds the pre-restore library.
        val safety = (result as RestoreResult.Success).safetyDir
        assertEquals("changed", File(safety, "4-media/c1/audio.m4a").readText())
        assertTrue(File(safety, "4-media/c2/new.jpg").exists())
        // Receipts come back with the backup, and the ones added since are kept in the safety copy.
        assertEquals("receipt bytes", File(lib.receiptsDir, "7.jpg").readText())
        assertFalse(File(lib.receiptsDir, "8.jpg").exists())
        assertEquals("new receipt", File(safety, "6-receipts/8.jpg").readText())
        assertFalse(File(lib.workDir, "staging").exists())
    }

    @Test
    fun restoreFromBackupWithoutReceipts_emptiesLiveFolder_andKeepsReceiptsInSafetyCopy() {
        // A backup made before the Expenses module has no receipts folder.
        val older = Library(context, tmp.newFolder("older"))
        older.fill()
        older.receiptsDir.deleteRecursively()
        val dir = tmp.newFolder("older-dest")
        val olderZip = File(dir, BackupEngine(older.source()).run(DirectoryBackupDestination(dir), now = 1741064767000L).name)
        assertTrue(zipEntries(olderZip).keys.none { it.startsWith("files/expenses/receipts/") })

        File(lib.receiptsDir, "9.jpg").writeText("live receipt")
        val result = RestoreApplier(lib.targets()).apply(olderZip, now = 100)

        assertTrue("$result", result is RestoreResult.Success)
        assertTrue(lib.receiptsDir.walkTopDown().none { it.isFile })
        val safety = (result as RestoreResult.Success).safetyDir
        assertEquals("live receipt", File(safety, "6-receipts/9.jpg").readText())
        assertEquals("receipt bytes", File(safety, "6-receipts/7.jpg").readText())
    }

    @Test
    fun failedSwap_rollsBackFilesAndSettings() {
        File(lib.mediaDir, "c1/audio.m4a").writeText("current media")
        lib.prefs.edit().putBoolean("on_device_only", false).commit()
        val before = lib.dataTree()
        val settingsBefore = lib.settings.exportJson()

        for (failAt in listOf("safety:media", "install:ideas.db", "install:media", "install:pdf", "settings")) {
            val result = RestoreApplier(lib.targets()).apply(zip, beforeStep = { if (it == failAt) error("boom at $it") }, now = 5)
            assertEquals(failAt, RestoreResult.Failed("boom at $failAt", rolledBack = true), result)
            assertEquals(failAt, before, lib.dataTree())
            assertEquals(failAt, settingsBefore, lib.settings.exportJson())
            assertEquals(failAt, ManifestCounts(1, 1, 1), DatabaseSnapshot.counts(lib.dbFile))
            assertFalse(failAt, File(lib.workDir, "staging").exists())
        }
    }

    @Test
    fun libraryChangedWhilePreparing_refusesTheSwap_andKeepsTheNewCapture() {
        val targets = lib.targets()
        val stamp = LibraryStamp.of(targets)
        File(lib.mediaDir, "c2/new.jpg").apply { parentFile!!.mkdirs() }.writeText("captured during restore")
        val before = lib.dataTree()
        var closed = false

        val result = RestoreApplier(lib.targets(closeDatabase = { closed = true })).apply(zip, libraryStamp = stamp)

        assertTrue("$result", result is RestoreResult.Rejected && result.reason == RejectReason.LIBRARY_CHANGED)
        assertFalse(closed)
        assertEquals(before, lib.dataTree())
        assertFalse(File(lib.workDir, "staging").exists())
        assertFalse(File(lib.workDir, "safety").exists())
    }

    @Test
    fun unchangedLibrary_hasTheSameStamp_andChangesWhenAFileOrTheDatabaseChanges() {
        val targets = lib.targets()
        val stamp = LibraryStamp.of(targets)
        assertEquals(stamp, LibraryStamp.of(targets))
        File(lib.mediaDir, "c1/audio.m4a").writeText("longer audio content")
        assertTrue(stamp != LibraryStamp.of(targets))
        val stamp2 = LibraryStamp.of(targets)
        File(lib.dbFile.path + "-wal").writeText("wal")
        assertTrue(stamp2 != LibraryStamp.of(targets))
    }

    @Test
    fun swapKilledHalfWay_isRepairedAtNextStart() {
        val before = lib.dataTree()
        // The process dies after the live items moved to safety and a new database was installed.
        val marker = File(lib.workDir, "swap-in-progress")
        val safety = File(lib.workDir, "safety/8").apply { mkdirs() }
        val moves = listOf(lib.dbFile to File(safety, "0-ideas.db"), lib.mediaDir to File(safety, "4-media"), lib.pdfDir to File(safety, "5-pdf"))
        RestoreRecovery.writeMarker(lib.workDir, moves)
        for ((live, saved) in moves) move(live, saved)
        // New database installed, media half installed, nothing else.
        lib.dbFile.parentFile!!.mkdirs()
        lib.dbFile.writeText("new database")
        File(lib.mediaDir, "partial/x.jpg").apply { parentFile!!.mkdirs() }.writeText("partial")

        assertTrue(RestoreRecovery.recover(lib.workDir))

        assertEquals(before, lib.dataTree())
        assertFalse(marker.exists())
        assertFalse(File(lib.mediaDir, "partial").exists())
    }

    @Test
    fun recovery_withoutMarker_doesNothing_andSafetyCopiesAreDeletedOnlyWithoutMarker() {
        val safety = File(lib.workDir, "safety/1/x").apply { parentFile!!.mkdirs(); writeText("old") }
        assertFalse(RestoreRecovery.recover(lib.workDir))
        RestoreRecovery.writeMarker(lib.workDir, emptyList())
        RestoreRecovery.deleteSafetyCopies(lib.workDir)
        assertTrue("kept while a swap is unrepaired", safety.exists())
        assertTrue(RestoreRecovery.recover(lib.workDir))
        RestoreRecovery.deleteSafetyCopies(lib.workDir)
        assertFalse(File(lib.workDir, "safety").exists())
    }

    @Test
    fun successfulRestore_leavesNoMarker() {
        val result = RestoreApplier(lib.targets()).apply(zip, now = 3)
        assertTrue("$result", result is RestoreResult.Success)
        assertFalse(File(lib.workDir, "swap-in-progress").exists())
    }

    @Test
    fun failedSettingsRestore_rollsBackEverything() {
        lib.prefs.edit().putBoolean("on_device_only", false).commit()
        File(lib.mediaDir, "c1/audio.m4a").writeText("current media")
        val before = lib.dataTree()
        var calls = 0
        val flaky = object : SettingsBackup {
            override fun exportJson() = lib.settings.exportJson()
            override fun restoreJson(json: String) {
                if (calls++ == 0) {
                    lib.settings.restoreJson(json)
                    error("settings failed half way")
                }
                lib.settings.restoreJson(json)
            }
        }
        val settingsBefore = lib.settings.exportJson()
        val result = RestoreApplier(lib.targets(settings = flaky)).apply(zip)
        assertTrue("$result", result is RestoreResult.Failed && result.rolledBack)
        assertEquals(before, lib.dataTree())
        assertEquals(settingsBefore, lib.settings.exportJson())
    }

    @Test
    fun rejectedBackup_touchesNothing() {
        val before = lib.dataTree()
        var closed = false
        val bad = tmp.newFile("bad.zip")
        rewriteZip(zip, bad) { n, b -> if (n == "files/media/c1/audio.m4a") b.copyOf().also { it[0] = 0 } else b }
        val result = RestoreApplier(lib.targets(closeDatabase = { closed = true })).apply(bad)
        assertTrue("$result", result is RestoreResult.Rejected)
        assertFalse(closed)
        assertEquals(before, lib.dataTree())
        assertNull((result as? RestoreResult.Success))
    }

    @Test
    fun olderSchemaBackup_restores_andRoomMigratesIt() = runBlocking {
        val oldLib = Library(context, tmp.newFolder("old"))
        oldLib.fill(schemaVersion = 2)
        val dir = tmp.newFolder("oldDest")
        val made = BackupEngine(oldLib.source()).run(DirectoryBackupDestination(dir), now = 1)
        val oldZip = File(dir, made.name)
        assertEquals(2, made.manifest.schemaVersion)

        // Restore into a fresh app folder whose schema is the current one.
        val fresh = Library(context, tmp.newFolder("fresh"))
        val result = RestoreApplier(fresh.targets()).apply(oldZip)
        assertTrue("$result", result is RestoreResult.Success)
        assertEquals(2, DatabaseSnapshot.userVersion(fresh.dbFile))

        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            assertEquals("DONE", db.captureDao().getCapture("c1")?.status?.name)
            val card = db.cardDao().observeCards().first().single()
            assertEquals("card1", card.card.id)
            assertEquals("hello idea", db.cardDao().getExtraction("c1", dev.pfongkye.ideas.data.ExtractionKind.TRANSCRIPT)?.text)
            assertEquals(1, db.captureDao().listMedia("c1").size)
            // The migration indexed the restored card for search.
            assertEquals(listOf("card1"), dev.pfongkye.ideas.data.SearchRepository(db, db.searchDao()).search("hello").map { it.cardId })
        } finally {
            db.close()
        }
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.userVersion(fresh.dbFile))
    }

    @Test
    fun version7Backup_restores_andKeepsTheWaterLabelOnItsExpenses() = runBlocking {
        val oldLib = Library(context, tmp.newFolder("old7"))
        oldLib.fill(schemaVersion = 7) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (1, 'Food', 'restaurant', 1, 0, 1)")
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (2, 'Water', 'water', 2, 1, 1)")
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin) VALUES (3, 'Pets', 'tag', 3, 2, 0)")
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 150, 'EUR', 2, 'Evian', '', 20000, 'TEXT', 1, 1)")
        }
        val dir = tmp.newFolder("old7Dest")
        val made = BackupEngine(oldLib.source()).run(DirectoryBackupDestination(dir), now = 1)
        assertEquals(7, made.manifest.schemaVersion)

        val fresh = Library(context, tmp.newFolder("fresh7"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val dao = db.expenseDao()
            val water = dao.categories().single { it.id == 2L }
            assertTrue(water.archived && water.builtin && water.key == "Water")
            assertEquals("Water", dev.pfongkye.ideas.expenses.categoryLabel(context.resources, water))
            assertEquals(2L, dao.expense(1)?.categoryId)
            assertEquals(listOf(1L, 3L), dao.activeCategories().map { it.id })
        } finally {
            db.close()
        }
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.userVersion(fresh.dbFile))
    }

    @Test
    fun currentBackup_keepsRenamedAddedAndRemovedCategories() = runBlocking {
        val src = Library(context, tmp.newFolder("cur"))
        src.fill(schemaVersion = IdeasDatabase.VERSION) {
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin, `key`, archived) VALUES (1, 'Snacks', 'restaurant', 1, 0, 0, 'Food', 0)")
            it.execSQL("INSERT INTO expense_category (id, name, icon_key, color, sort, builtin, `key`, archived) VALUES (2, 'Pets', 'pet', 2, 1, 0, NULL, 1)")
        }
        val dir = tmp.newFolder("curDest")
        val made = BackupEngine(src.source()).run(DirectoryBackupDestination(dir), now = 1)
        val fresh = Library(context, tmp.newFolder("curFresh"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val cats = db.expenseDao().categories()
            assertEquals(listOf("Snacks" to false, "Pets" to true), cats.map { it.name to it.archived })
            assertEquals("Food", cats.first().key)
        } finally {
            db.close()
        }
    }

    @Test
    fun restore_keepsTheSignatureFolder() {
        val signatures = File(lib.pdfDir.parentFile, "pdf-signatures")
        File(signatures, "sig-1.json").apply { parentFile!!.mkdirs() }.writeText("{\"mine\":true}")
        File(lib.pdfDir, "doc-1/original.pdf").delete()

        val result = RestoreApplier(lib.targets()).apply(zip, now = 99)

        assertTrue("$result", result is RestoreResult.Success)
        assertEquals("{\"mine\":true}", File(signatures, "sig-1.json").readText())
        assertTrue(File(lib.pdfDir, "doc-1/original.pdf").exists())
    }

    @Test
    fun restore_keepsTheProfileFolder() {
        val profile = File(lib.pdfDir.parentFile, "profile")
        File(profile, "profile.enc").apply { parentFile!!.mkdirs() }.writeText("mine")
        File(profile, "profile.enc.bak").writeText("mine-bak")
        File(lib.pdfDir, "doc-1/original.pdf").delete()

        val result = RestoreApplier(lib.targets()).apply(zip, now = 99)

        assertTrue("$result", result is RestoreResult.Success)
        assertEquals("mine", File(profile, "profile.enc").readText())
        assertEquals("mine-bak", File(profile, "profile.enc.bak").readText())
    }

    @Test
    fun currentBackup_keepsTheReceiptLines() = runBlocking {
        val src = Library(context, tmp.newFolder("lines"))
        src.fill(schemaVersion = IdeasDatabase.VERSION) {
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 14944, 'EUR', NULL, 'Shop', '', 20000, 'RECEIPT', 1, 1)")
            it.execSQL("INSERT INTO receipt_line (expense_id, position, name, quantity_milli, unit, unit_price_minor, total_minor, discount_minor, discount_percent) VALUES (1, 0, 'GALBANI MASCARPONE', 2000, NULL, 257, 514, 155, 60)")
            it.execSQL("INSERT INTO receipt_line (expense_id, position, name, quantity_milli, unit, unit_price_minor, total_minor, discount_minor, discount_percent) VALUES (1, 1, 'LIME VRAC', 80, 'kg', 499, 40, 0, NULL)")
        }
        val dir = tmp.newFolder("linesDest")
        val made = BackupEngine(src.source()).run(DirectoryBackupDestination(dir), now = 1)
        val fresh = Library(context, tmp.newFolder("linesFresh"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val lines = db.expenseDao().receiptLines(1)
            assertEquals(listOf("GALBANI MASCARPONE", "LIME VRAC"), lines.map { it.name })
            assertEquals(155L, lines[0].discountMinor)
            assertEquals(60, lines[0].discountPercent)
            assertEquals("kg", lines[1].unit)
        } finally {
            db.close()
        }
    }

    @Test
    fun version8Backup_withoutLines_restoresWithNone() = runBlocking {
        val oldLib = Library(context, tmp.newFolder("old8"))
        oldLib.fill(schemaVersion = 8) {
            it.execSQL("INSERT INTO expense (id, amount_minor, currency, category_id, title, note, date_day, source, quantity, created_at) VALUES (1, 150, 'EUR', NULL, 'Evian', '', 20000, 'TEXT', 1, 1)")
        }
        val dir = tmp.newFolder("old8Dest")
        val made = BackupEngine(oldLib.source()).run(DirectoryBackupDestination(dir), now = 1)
        assertEquals(8, made.manifest.schemaVersion)
        val fresh = Library(context, tmp.newFolder("fresh8"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            assertEquals(150L, db.expenseDao().expense(1)?.amountMinor)
            assertTrue(db.expenseDao().receiptLines(1).isEmpty())
        } finally {
            db.close()
        }
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.userVersion(fresh.dbFile))
    }

    @Test
    fun version9Backup_restoresAndOpensAsCurrentVersion() = runBlocking {
        val oldLib = Library(context, tmp.newFolder("old9"))
        oldLib.fill(schemaVersion = 9)
        val dir = tmp.newFolder("old9Dest")
        val made = BackupEngine(oldLib.source()).run(DirectoryBackupDestination(dir), now = 1)
        assertEquals(9, made.manifest.schemaVersion)
        val fresh = Library(context, tmp.newFolder("fresh9"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val card = db.cardDao().observeCard("card1").first()!!
            assertEquals(dev.pfongkye.ideas.data.CardKind.IDEA, card.card.kind)
            assertTrue(card.tasks.isEmpty())
        } finally {
            db.close()
        }
        assertEquals(IdeasDatabase.VERSION, DatabaseSnapshot.userVersion(fresh.dbFile))
    }

    @Test
    fun newerBackup_isRefusedByTheCurrentVersion() {
        assertEquals(SchemaDecision.NEWER_REFUSED, SchemaCompatibility.decide(IdeasDatabase.VERSION + 1, IdeasDatabase.VERSION))
        assertEquals(SchemaDecision.NEWER_REFUSED, SchemaCompatibility.decide(13, 12))
    }

    @Test
    fun currentBackup_keepsTheChecklistAndTheKind() = runBlocking {
        val src = Library(context, tmp.newFolder("todo"))
        src.fill(schemaVersion = IdeasDatabase.VERSION) {
            it.execSQL("UPDATE card SET kind = 'TODO', eventStartAt = 1000, eventAllDay = 1 WHERE id = 'card1'")
            it.execSQL("INSERT INTO card_task (id, cardId, text, done, dueAt, dueHasTime, position, createdAt) VALUES ('t1', 'card1', 'Buy milk', 0, 5000, 1, 0, 1)")
            it.execSQL("INSERT INTO card_task (id, cardId, text, done, dueAt, dueHasTime, position, createdAt) VALUES ('t2', 'card1', 'Call Sam', 1, NULL, 0, 1, 2)")
        }
        val dir = tmp.newFolder("todoDest")
        val made = BackupEngine(src.source()).run(DirectoryBackupDestination(dir), now = 1)
        val fresh = Library(context, tmp.newFolder("todoFresh"))
        val result = RestoreApplier(fresh.targets(appSchemaVersion = IdeasDatabase.VERSION)).apply(File(dir, made.name))
        assertTrue("$result", result is RestoreResult.Success)
        val db = Room.databaseBuilder(context, IdeasDatabase::class.java, fresh.dbFile.path).addMigrations(*IdeasDatabase.MIGRATIONS).allowMainThreadQueries().build()
        try {
            val card = db.cardDao().observeCard("card1").first()!!
            assertEquals(dev.pfongkye.ideas.data.CardKind.TODO, card.card.kind)
            assertEquals(1000L, card.card.eventStartAt)
            assertTrue(card.card.eventAllDay)
            assertEquals(listOf("Buy milk", "Call Sam"), card.tasks.sortedBy { it.position }.map { it.text })
            assertEquals(5000L, card.tasks.first { it.id == "t1" }.dueAt)
        } finally {
            db.close()
        }
    }
}
