package dev.pfongkye.ideas.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupManifestTest {
    @Test
    fun manifest_roundTrips() {
        val m = BackupManifest(
            formatVersion = 1, appVersionName = "0.1.0", appVersionCode = 1, schemaVersion = 3, createdAt = 42,
            counts = ManifestCounts(2, 3, 4),
            files = listOf(ManifestFile("database/ideas.db", 10, "ab"), ManifestFile("files/media/c1/a.jpg", 5, "cd")),
        )
        assertEquals(m, BackupManifest.parse(m.toJson()))
        assertEquals(15, m.totalBytes)
    }

    @Test
    fun parse_returnsNullForGarbage() {
        assertNull(BackupManifest.parse("not json"))
        assertNull(BackupManifest.parse("{}"))
        assertNotNull(BackupManifest.parse("""{"formatVersion":1,"appVersionName":"a","appVersionCode":1,"schemaVersion":3,"createdAt":1,"counts":{"captures":0,"cards":0,"media":0},"files":[],"future":true}"""))
    }

    @Test
    fun paths_unsafeAreRejected() {
        for (bad in listOf("", "/etc/passwd", "../x", "files/media/../../x", "a\\b", "C:/x", "files//x", "./x", "files/media/.")) {
            assertFalse(bad, BackupPaths.isSafe(bad))
        }
        assertTrue(BackupPaths.isSafe("files/media/c1/a.jpg"))
    }

    @Test
    fun paths_allowList() {
        assertTrue(BackupPaths.isAllowed("manifest.json"))
        assertTrue(BackupPaths.isAllowed("database/ideas.db"))
        assertTrue(BackupPaths.isAllowed("settings.json"))
        assertTrue(BackupPaths.isAllowed("files/media/c1/a.jpg"))
        assertTrue(BackupPaths.isAllowed("noBackupFilesDir/pdf/d1/original.pdf"))
        assertTrue(BackupPaths.isAllowed("files/expenses/receipts/7.jpg"))
        assertFalse(BackupPaths.isAllowed("files/expenses/receipts/"))
        assertFalse(BackupPaths.isAllowed("noBackupFilesDir/models/gemma.litertlm"))
        assertFalse(BackupPaths.isAllowed("cache/x"))
        assertFalse(BackupPaths.isAllowed("shared_prefs/secrets.xml"))
        assertFalse(BackupPaths.isAllowed("files/media/"))
    }

    @Test
    fun settingsAllowList() {
        for (ok in listOf("on_device_only", "speech_language", "enabled_modules", "headset_trigger_enabled", "ondevice_image_model",
            "ondevice_pdf_pages", "models_allow_mobile_data", "ai_mode_structuring",
            "model_license_gemma-3n")) {
            assertTrue(ok, SettingsAllowList.isAllowed(ok))
        }
        for (bad in listOf("key_gemini", "key_openai", "key_openrouter", "ai_provider_structuring", "ai_model_structuring_openrouter",
            "openrouter_deny_data_collection", "named_huggingface", "ondevice_loading_model", "model_benchmark_gemma",
            "ai_model_api_key", "ai_provider_token", "ai_provider_speech_to_text", "ai_model_image_reading_openai", "unknown_new_key", "ai_mode_")) {
            assertFalse(bad, SettingsAllowList.isAllowed(bad))
        }
    }
}
