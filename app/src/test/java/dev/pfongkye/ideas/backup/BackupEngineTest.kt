package dev.pfongkye.ideas.backup

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
class BackupEngineTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lib: Library
    private lateinit var dest: DirectoryBackupDestination
    private lateinit var destDir: File

    @Before
    fun setUp() {
        lib = Library(ApplicationProvider.getApplicationContext(), tmp.newFolder("app"))
        lib.fill()
        destDir = tmp.newFolder("dest")
        dest = DirectoryBackupDestination(destDir)
    }

    private fun backup(): Pair<BackupResult, File> {
        val result = BackupEngine(lib.source()).run(dest, now = 1741064767000L)
        return result to File(destDir, result.name)
    }

    @Test
    fun zipRoundTrip_containsExpectedEntriesOnly_andValidates() {
        val progress = mutableListOf<BackupProgress>()
        val result = BackupEngine(lib.source()).run(dest, now = 1741064767000L, onProgress = { progress += it })
        val zip = File(destDir, result.name)

        assertTrue(BackupFormat.parseName(result.name) != null)
        assertEquals(
            setOf(
                "manifest.json", "database/ideas.db", "settings.json", "files/media/c1/audio.m4a", "files/media/c1/page.ink",
                "noBackupFilesDir/pdf/doc-1/original.pdf", "noBackupFilesDir/pdf/doc-1/overlay.json",
                "files/expenses/receipts/7.jpg",
            ),
            zipEntries(zip).keys,
        )
        assertEquals("manifest.json", java.util.zip.ZipFile(zip).use { it.entries().nextElement().name })
        assertEquals(ManifestCounts(captures = 1, cards = 1, media = 1), result.manifest.counts)
        assertEquals(3, result.manifest.schemaVersion)
        assertEquals(zip.length(), result.zipBytes)
        assertEquals(7, progress.size)
        assertEquals(BackupProgress(7, 7, result.manifest.totalBytes, result.manifest.totalBytes), progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> b.bytesDone >= a.bytesDone && b.filesDone == a.filesDone + 1 })
        assertTrue(ValidationResultOk(RestoreValidator(3).validate(zip)))
        assertNotNull(BackupVerifier.verifyStructure(zip))
        assertEquals(result.manifest, zip.inputStream().use { BackupVerifier.peekManifest(it) })
        assertEquals(emptyList<String>(), lib.workDir.list().orEmpty().toList())
    }

    @Test
    fun snapshotIsAConsistentDatabaseWithTheSameRows() {
        val (_, zip) = backup()
        val out = tmp.newFile("snap.db")
        out.writeBytes(zipEntries(zip).getValue("database/ideas.db"))
        assertEquals(3, DatabaseSnapshot.userVersion(out))
        assertTrue(DatabaseSnapshot.isIntact(out))
        assertEquals(ManifestCounts(1, 1, 1), DatabaseSnapshot.counts(out))
    }

    @Test
    fun noSecretsOrExcludedDataInBackup() {
        val (_, zip) = backup()
        assertNoSecrets(zip)
        val entries = zipEntries(zip)
        assertTrue(entries.keys.none { it.contains("models") || it.contains("cache") || it.contains("secrets") })
        val settings = String(entries.getValue("settings.json"))
        assertTrue(settings.contains("on_device_only"))
        assertTrue(settings.contains("ai_mode_structuring"))
        assertFalse(settings.contains("ondevice_loading_model"))
        assertFalse(settings.contains("model_benchmark"))
    }

    @Test
    fun secretGuard_failsWhenASecretKeyIsAddedToTheBackup() {
        val leaky = object : SettingsBackup {
            override fun exportJson() = """{"entries":[{"key":"key_gemini","type":"string","value":"${Library.SECRET_VALUE}"}]}"""
            override fun restoreJson(json: String) = Unit
        }
        val result = BackupEngine(lib.source(leaky)).run(dest, now = 5)
        try {
            assertNoSecrets(File(destDir, result.name))
            fail("guard missed the leak")
        } catch (e: AssertionError) {
            assertTrue(e.message!!, e.message!!.contains("secret"))
        }
        // Real prefs given a secret-looking key under an allowed prefix are still filtered by the allow-list.
        lib.prefs.edit().putString("ai_provider_api_key", Library.SECRET_VALUE).putString("key_openai", Library.SECRET_VALUE).commit()
        val ok = BackupEngine(lib.source()).run(dest, now = 6)
        assertNoSecrets(File(destDir, ok.name))
    }

    private fun assertNoSecrets(zip: File) {
        val forbiddenNames = listOf("key_gemini", "key_openai", "named_", "bank_connection", "huggingface", "api_key", "ondevice_loading_model", "model_benchmark_", "secrets")
        for ((name, bytes) in zipEntries(zip)) {
            if (name == "database/ideas.db" || name.startsWith("files/") || name.startsWith("noBackupFilesDir/")) continue
            val text = String(bytes)
            assertFalse("secret value in $name", text.contains(Library.SECRET_VALUE))
            forbiddenNames.forEach { assertFalse("secret key name $it in $name", text.contains(it)) }
        }
        zipEntries(zip).forEach { (name, bytes) -> assertFalse("secret value in $name", String(bytes, Charsets.ISO_8859_1).contains(Library.SECRET_VALUE)) }
    }

    @Test
    fun cancel_removesPartialOutput() {
        var calls = 0
        try {
            BackupEngine(lib.source()).run(dest, now = 7, isCancelled = { ++calls > 20 })
            fail("expected cancel")
        } catch (e: BackupCancelledException) {
            // expected
        }
        assertEquals(emptyList<BackupFileInfo>(), dest.list())
        assertEquals(emptyList<String>(), lib.workDir.list().orEmpty().toList())
    }

    @Test
    fun cancelDuringWrite_removesPartialOutput() {
        var progressed = 0
        var cancelled = false
        try {
            BackupEngine(lib.source()).run(dest, now = 8, onProgress = { if (++progressed == 2) cancelled = true }, isCancelled = { cancelled })
            fail("expected cancel")
        } catch (e: BackupCancelledException) {
            // expected
        }
        assertEquals(emptyList<BackupFileInfo>(), dest.list())
    }

    @Test
    fun fileChangedDuringBackup_failsAndRemovesOutput() {
        val engine = BackupEngine(lib.source())
        val media = File(lib.mediaDir, "c1/audio.m4a")
        try {
            engine.run(dest, now = 9, onProgress = { media.writeText("changed after it was hashed, longer") })
            fail("expected failure")
        } catch (e: BackupException) {
            assertTrue(e.message!!.contains("changed"))
        }
        assertEquals(emptyList<BackupFileInfo>(), dest.list())
    }

    @Test
    fun listAndSort_overDestination() {
        BackupEngine(lib.source()).run(dest, now = 1741064767000L)
        BackupEngine(lib.source()).run(dest, now = 1741064767000L + 3_600_000)
        File(destDir, "other.txt").writeText("x")
        val sorted = BackupFormat.sortBackups(dest.list())
        assertEquals(2, sorted.size)
        assertTrue(sorted[0].name > sorted[1].name)
    }

    @Test
    fun verifier_rejectsStructureMismatch() {
        val (_, zip) = backup()
        val extra = tmp.newFile("extra.zip")
        rewriteZip(zip, extra, extra = mapOf("files/media/c1/other.jpg" to byteArrayOf(1)))
        assertNull(BackupVerifier.verifyStructure(extra))
        val noManifest = tmp.newFile("nomani.zip")
        rewriteZip(zip, noManifest) { n, b -> if (n == "manifest.json") null else b }
        assertNull(BackupVerifier.verifyStructure(noManifest))
        assertNull(BackupVerifier.verifyStructure(tmp.newFile("empty.zip")))
    }

    private fun ValidationResultOk(r: ValidationResult) = r is ValidationResult.Valid

    @Test
    fun voiceFillingLeavesNothingInTheBackup() {
        // Temporary audio of a dictation is in the cache folder, next to nothing that a backup reads.
        File(lib.cacheDir, "dictation/dictation-1.m4a").apply { parentFile!!.mkdirs() }.writeText("VOICE-AUDIO")
        // A transcript or a proposed value is never written: even a folder made for it by mistake is not read.
        File(lib.pdfDir.parentFile, "pdf-voice-fill/transcript.txt").apply { parentFile!!.mkdirs() }.writeText("VOICE-TRANSCRIPT")

        val (result, zip) = backup()

        val entries = zipEntries(zip)
        assertTrue(entries.keys.none { it.contains("dictation") || it.contains("voice") || it.contains("cache/") })
        assertTrue(result.manifest.files.none { it.path.contains("dictation") || it.path.contains("voice") })
        assertTrue(entries.values.none { String(it).contains("VOICE-AUDIO") || String(it).contains("VOICE-TRANSCRIPT") })
        for (path in listOf(
            "cache/dictation/dictation-1.m4a", "noBackupFilesDir/pdf-voice-fill/transcript.txt", "files/voice-fill/x",
            "noBackupFilesDir/voice-fill/fills.json", "noBackupFilesDir/pdf-voice-fill",
        )) {
            assertFalse(path, BackupPaths.isAllowed(path))
        }
        // The notice flag of the editor and any transcript key are not settings that a backup carries.
        for (key in listOf("voice_fill_cloud_notice_seen", "voice_fill_transcript", "voice_fill_last_statement")) {
            assertFalse(key, SettingsAllowList.isAllowed(key))
        }
    }

    @Test
    fun signatureFolderNextToPdf_isNeverBackedUp() {
        // Signatures live in noBackupFilesDir/pdf-signatures, a sibling of noBackupFilesDir/pdf.
        val signatures = File(lib.pdfDir.parentFile, "pdf-signatures")
        File(signatures, "sig-1.ink").apply { parentFile!!.mkdirs() }.writeText("SIGNATURE-INK")
        File(signatures, "sig-1.json").writeText("{}")

        val (result, zip) = backup()

        val entries = zipEntries(zip).keys
        assertTrue("noBackupFilesDir/pdf/doc-1/original.pdf" in entries)
        assertTrue("noBackupFilesDir/pdf/doc-1/overlay.json" in entries)
        assertTrue(entries.none { it.contains("pdf-signatures") || it.contains("sig-1") })
        assertTrue(result.manifest.files.none { it.path.contains("pdf-signatures") })
        assertFalse(BackupPaths.isAllowed("noBackupFilesDir/pdf-signatures/sig-1.ink"))
        assertTrue(BackupPaths.isAllowed("noBackupFilesDir/pdf/doc-1/original.pdf"))
        assertTrue(zipEntries(zip).values.none { String(it).contains("SIGNATURE-INK") })
    }

    @Test
    fun profileFolder_isNeverBackedUp() {
        val profile = File(lib.pdfDir.parentFile, "profile")
        File(profile, "profile.enc").apply { parentFile!!.mkdirs() }.writeText("PROFILE-SECRET")
        File(profile, "profile.enc.bak").writeText("PROFILE-SECRET")

        val (result, zip) = backup()

        assertTrue(zipEntries(zip).keys.none { it.contains("profile") })
        assertTrue(result.manifest.files.none { it.path.contains("profile") })
        assertTrue(zipEntries(zip).values.none { String(it).contains("PROFILE-SECRET") })
        assertFalse(BackupPaths.isAllowed("noBackupFilesDir/profile/profile.enc"))
        assertFalse(BackupPaths.isAllowed("noBackupFilesDir/profile"))
    }
}
