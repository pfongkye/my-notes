package dev.pfongkye.ideas.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.ImageContentParser
import dev.pfongkye.ideas.ai.pipeline.ProcessingQueue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Serves in-memory files under `content://test/<name>`; the MIME type is the extension of the name. */
class TestProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri): String? = files[uri.lastPathSegment]?.first
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val bytes = files.getValue(uri.lastPathSegment!!).second
        val file = File.createTempFile("test", ".bin").apply { writeBytes(bytes); deleteOnExit() }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        val files = mutableMapOf<String, Pair<String, ByteArray>>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CaptureRepositoryTest {
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var repo: CaptureRepository
    private val queued = mutableListOf<String>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Robolectric.setupContentProvider(TestProvider::class.java, "test")
        TestProvider.files.clear()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = CaptureRepository(
            context,
            db.captureDao(),
            object : ProcessingQueue {
                override fun enqueue(captureId: String) { queued += captureId }
                override fun retry(captureId: String) = Unit
            },
        )
    }

    @After
    fun tearDown() {
        db.close()
        File(context.filesDir, "media").deleteRecursively()
    }

    private fun add(name: String, mime: String, size: Int): Uri {
        TestProvider.files[name] = mime to ByteArray(size) { 1 }
        return Uri.parse("content://test/$name")
    }

    @Test
    fun importLimitMatchesTheReadLimit() {
        assertEquals(ImageContentParser.MAX_INLINE_FILE_BYTES, MediaFiles.MAX_IMPORT_BYTES)
    }

    @Test
    fun importCapture_copiesFilesAndQueues() = runBlocking {
        val id = repo.importCapture(listOf(add("a", "image/jpeg", 100), add("b", "application/pdf", 50)))
        assertEquals(listOf(id), queued)
        val media = repo.listMedia(id)
        assertEquals(2, media.size)
        assertTrue(media.all { File(context.filesDir, it.relativePath).exists() })
    }

    @Test
    fun importCapture_overTheCapStoresNothing() = runBlocking {
        val ok = add("ok", "image/png", 100)
        val big = add("big", "image/png", (MediaFiles.MAX_IMPORT_BYTES + 1).toInt())
        try {
            repo.importCapture(listOf(ok, big))
            fail("expected ImportException")
        } catch (e: ImportException) {
            // expected
        }
        assertTrue(queued.isEmpty())
        assertTrue(File(context.filesDir, "media").listFiles().orEmpty().isEmpty())
        assertNull(db.captureDao().pendingCaptureIds().firstOrNull())
    }

    @Test
    fun importCapture_unsupportedTypeStoresNothing() = runBlocking {
        try {
            repo.importCapture(listOf(add("g", "image/gif", 10)))
            fail("expected ImportException")
        } catch (e: ImportException) {
            // expected
        }
        assertTrue(File(context.filesDir, "media").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun rollbackVoiceCapture_keepsTheRecordingAndAllowsASecondSave() = runBlocking {
        val voice = repo.prepareVoiceCapture()
        voice.file.writeBytes(byteArrayOf(1, 2, 3))
        repo.registerVoiceCapture(voice)
        try {
            repo.attachMedia(voice.captureId, listOf(add("a", "image/jpeg", 10), add("g", "image/gif", 10)))
            fail("expected ImportException")
        } catch (e: ImportException) {
            repo.rollbackVoiceCapture(voice)
        }
        assertTrue(voice.file.exists())
        assertEquals(listOf(voice.file.name), voice.file.parentFile!!.list()!!.toList())
        assertTrue(repo.listMedia(voice.captureId).isEmpty())

        repo.registerVoiceCapture(voice)
        repo.attachMedia(voice.captureId, listOf(add("a", "image/jpeg", 10)))
        repo.finishVoiceCapture(voice, 1000)
        assertEquals(listOf(voice.captureId), queued)
        assertEquals(2, repo.listMedia(voice.captureId).size)
        assertNotNull(voice.file)
        assertFalse(repo.listMedia(voice.captureId).any { it.kind == MediaKind.TEXT })
    }
}
