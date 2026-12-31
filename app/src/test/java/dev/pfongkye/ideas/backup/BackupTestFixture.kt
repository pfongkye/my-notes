package dev.pfongkye.ideas.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** A fake app data folder with a database, media, PDFs, models, a cache and preferences. */
class Library(val context: Context, val root: File) {
    val dbFile = File(root, "databases/ideas.db")
    val mediaDir = File(root, "files/media")
    val pdfDir = File(root, "noBackupFilesDir/pdf")
    val receiptsDir = File(root, "files/expenses/receipts")
    val modelsDir = File(root, "noBackupFilesDir/models")
    val cacheDir = File(root, "cache")
    val workDir = File(root, "noBackupFilesDir/backup-work")
    val prefs = context.getSharedPreferences("settings-" + UUID.randomUUID(), Context.MODE_PRIVATE)
    val secrets = context.getSharedPreferences("secrets-" + UUID.randomUUID(), Context.MODE_PRIVATE)
    val settings = PrefsSettingsBackup(prefs)

    fun fill(schemaVersion: Int = 3, extra: (SQLiteDatabase) -> Unit = {}) {
        createSchemaDatabase(dbFile, schemaVersion) {
            it.execSQL("INSERT INTO capture (id, type, createdAt, updatedAt, status, error) VALUES ('c1', 'VOICE', 1, 2, 'DONE', NULL)")
            it.execSQL("INSERT INTO media (id, captureId, kind, relativePath, durationMs, sizeBytes, createdAt, updatedAt) VALUES ('m1', 'c1', 'AUDIO', 'media/c1/audio.m4a', 1000, 10, 1, 2)")
            if (schemaVersion >= 2) {
                it.execSQL("INSERT INTO extraction (id, captureId, mediaId, kind, text, provider, model, language, createdAt) VALUES ('e1', 'c1', 'm1', 'TRANSCRIPT', 'hello idea', 'GEMINI', 'm', 'en', 3)")
                it.execSQL("INSERT INTO card (id, title, summary, bodyMd, status, createdAt, updatedAt, userEditedFields, promptVersion) VALUES ('card1', 'T', 'S', 'B', 'INBOX', 4, 5, 'title', 'structure.v1')")
                it.execSQL("INSERT INTO card_capture (cardId, captureId) VALUES ('card1', 'c1')")
            }
            extra(it)
        }
        write(mediaDir, "c1/audio.m4a", "audio bytes")
        write(mediaDir, "c1/page.ink", "ink sidecar")
        write(pdfDir, "doc-1/original.pdf", "%PDF-1.4 original")
        write(pdfDir, "doc-1/overlay.json", "{}")
        write(receiptsDir, "7.jpg", "receipt bytes")
        write(modelsDir, "gemma.litertlm", "HUGE MODEL")
        write(cacheDir, "tmp.bin", "cache")
        prefs.edit()
            .putBoolean("on_device_only", true)
            .putString("speech_language", "FR")
            .putStringSet("enabled_modules", setOf("pdf", "draw"))
            .putInt("ondevice_pdf_pages", 3)
            .putString("ai_mode_structuring", "ON_DEVICE")
            .putBoolean("model_license_gemma", true)
            .putString("ondevice_loading_model", "/data/models/x")
            .putString("model_benchmark_gemma", "{}")
            .commit()
        secrets.edit().putString("key_gemini", SECRET_VALUE).putString("named_huggingface", SECRET_VALUE).putString("named_bank_connection", SECRET_VALUE).commit()
    }

    fun targets(closeDatabase: () -> Unit = {}, settings: SettingsBackup = this.settings, appSchemaVersion: Int = 3,
        syncRestoreFlag: dev.pfongkye.ideas.sync.SyncRestoreFlag = dev.pfongkye.ideas.sync.SyncRestoreFlag.None,
    ) = RestoreTargets(
        databaseFile = dbFile, mediaDir = mediaDir, pdfDir = pdfDir, receiptsDir = receiptsDir, workDir = workDir,
        settings = settings, appSchemaVersion = appSchemaVersion, closeDatabase = closeDatabase, syncRestoreFlag = syncRestoreFlag,
    )

    fun source(settings: SettingsBackup = this.settings) = BackupSource(
        databaseFile = dbFile, mediaDir = mediaDir, pdfDir = pdfDir, receiptsDir = receiptsDir, settings = settings, workDir = workDir,
        appVersionName = "0.1.0", appVersionCode = 1,
    )

    /** Every file under the library data (not models and cache), as relative path to text. */
    fun dataTree(): Map<String, String> =
        (tree(mediaDir, "files/media") + tree(pdfDir, "noBackupFilesDir/pdf") + tree(receiptsDir, "files/expenses/receipts") + mapOf("db" to dbFile.takeIf { it.exists() }?.readBytes()?.contentHashCode().toString()))

    private fun tree(dir: File, prefix: String): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }.associate { "$prefix/${it.relativeTo(dir).invariantSeparatorsPath}" to it.readText() }

    private fun write(dir: File, path: String, text: String) {
        File(dir, path).apply { parentFile!!.mkdirs() }.writeText(text)
    }

    companion object {
        const val SECRET_VALUE = "SECRET-VALUE-do-not-leak-123"
    }
}

fun createSchemaDatabase(file: File, version: Int, fill: (SQLiteDatabase) -> Unit) {
    file.parentFile!!.mkdirs()
    val schema = JSONObject(File(System.getProperty("roomSchemaDir")!!, "$version.json").readText()).getJSONObject("database")
    val db = SQLiteDatabase.openOrCreateDatabase(file, null)
    db.use {
        val entities = schema.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            it.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices")
            for (j in 0 until (indices?.length() ?: 0)) {
                it.execSQL(indices!!.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = schema.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) it.execSQL(setup.getString(i))
        fill(it)
        it.version = version
    }
}

/** Copies [src] to [dst], letting [transform] change or drop each entry, then adds [extra] entries. Manifest and hashes are not recomputed. */
fun rewriteZip(
    src: File,
    dst: File,
    extra: Map<String, ByteArray> = emptyMap(),
    transform: (String, ByteArray) -> ByteArray? = { _, b -> b },
) {
    ZipFile(src).use { zip ->
        ZipOutputStream(dst.outputStream()).use { out ->
            for (e in zip.entries()) {
                val bytes = transform(e.name, zip.getInputStream(e).readBytes()) ?: continue
                out.putNextEntry(ZipEntry(e.name))
                out.write(bytes)
                out.closeEntry()
            }
            for ((name, bytes) in extra) {
                out.putNextEntry(ZipEntry(name))
                out.write(bytes)
                out.closeEntry()
            }
        }
    }
}

fun zipEntries(file: File): Map<String, ByteArray> =
    ZipFile(file).use { zip -> zip.entries().asSequence().associate { it.name to zip.getInputStream(it).readBytes() } }
