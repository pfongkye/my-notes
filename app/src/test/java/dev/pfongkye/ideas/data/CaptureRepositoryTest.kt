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
import dev.pfongkye.ideas.draw.DrawingFiles
import dev.pfongkye.ideas.draw.PendingDrawing
import kotlinx.coroutines.flow.first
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
    private val retried = mutableListOf<String>()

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
                override suspend fun enqueue(captureId: String) { queued += captureId }
                override suspend fun retry(captureId: String) { retried += captureId }
                override suspend fun stop(captureId: String) {}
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

    private fun drawing(png: Int = 100, strokes: String = "strokes"): PendingDrawing {
        val dir = File(context.cacheDir, "drawings").apply { mkdirs() }
        val file = File(dir, "${System.nanoTime()}.png").apply { writeBytes(ByteArray(png) { 7 }) }
        return PendingDrawing(file, DrawingFiles.sidecarOf(file).apply { writeText(strokes) })
    }

    @Test
    fun importCapture_storesADrawingAsAnImageWithItsStrokes() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        assertEquals(listOf(id), queued)
        val media = repo.listMedia(id).single()
        assertEquals(MediaKind.IMAGE, media.kind)
        assertEquals(CaptureType.IMAGE, db.captureDao().getCapture(id)!!.type)
        val png = repo.mediaFile(media)
        assertEquals("png", png.extension)
        assertEquals("strokes", DrawingFiles.strokesOf(png)!!.readText())
        assertEquals(png.path, repo.drawingStrokes(media.id)?.path?.replace(".ink", ".png"))
    }

    @Test
    fun drawingStrokes_isNullForAPhoto() = runBlocking {
        val id = repo.importCapture(listOf(add("a", "image/jpeg", 10)))
        assertNull(repo.drawingStrokes(repo.listMedia(id).single().id))
    }

    @Test
    fun drawingBiggerThanTheCapIsRefusedAndLeavesNoFiles() = runBlocking {
        val big = drawing(png = (MediaFiles.MAX_IMPORT_BYTES + 1).toInt())
        try {
            repo.importCapture(emptyList(), drawings = listOf(big))
            fail("expected ImportException")
        } catch (e: ImportException) {
            // expected
        }
        assertTrue(File(context.filesDir, "media").listFiles().orEmpty().all { it.listFiles().orEmpty().isEmpty() })
        assertTrue(queued.isEmpty())
    }

    @Test
    fun replaceDrawing_swapsFilesDropsTheReadingAndQueuesAgain() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing(png = 10, strokes = "old")))
        val media = repo.listMedia(id).single()
        db.captureDao().updateCaptureStatus(id, CaptureStatus.DONE, null, 5)
        db.cardDao().upsertExtraction(
            ExtractionEntity("x1", id, media.id, ExtractionKind.OCR, "old text", "GEMINI", "m", null, 1),
        )
        db.cardDao().upsertExtraction(
            ExtractionEntity("x2", id, null, ExtractionKind.TRANSCRIPT, "voice", "GEMINI", "m", null, 1),
        )

        assertTrue(repo.replaceDrawing(media.id, drawing(png = 40, strokes = "new")))

        val file = repo.mediaFile(media)
        assertEquals(40, file.length())
        assertEquals("new", DrawingFiles.strokesOf(file)!!.readText())
        assertEquals(40L, repo.listMedia(id).single().sizeBytes)
        assertEquals(CaptureStatus.QUEUED, db.captureDao().getCapture(id)!!.status)
        // Only the reading of the edited image goes. A voice transcript is kept.
        assertEquals(listOf("x2"), db.cardDao().getExtractions(id).map { it.id })
        assertEquals(listOf(id), retried)
        assertEquals(setOf(file.name, DrawingFiles.sidecarOf(file).name), file.parentFile!!.list()!!.toSet())
    }

    @Test
    fun replaceDrawing_unknownMediaReturnsFalse() = runBlocking {
        assertFalse(repo.replaceDrawing("nope", drawing()))
        assertTrue(retried.isEmpty())
    }

    @Test
    fun replaceDrawing_failureWhileSwappingKeepsTheOldPairAndReadsItAgain() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing(png = 10, strokes = "old")))
        val media = repo.listMedia(id).single()
        val file = repo.mediaFile(media)
        val sidecar = DrawingFiles.sidecarOf(file)
        // A non-empty directory in place of the strokes file makes the second move fail.
        sidecar.delete()
        sidecar.mkdirs()
        File(sidecar, "blocker").writeText("x")

        try {
            repo.replaceDrawing(media.id, drawing(png = 40, strokes = "new"))
            fail("expected the swap to fail")
        } catch (e: java.io.IOException) {
            // expected
        }

        assertEquals(10, file.length())
        assertEquals(10L, repo.listMedia(id).single().sizeBytes)
        assertEquals(CaptureStatus.QUEUED, db.captureDao().getCapture(id)!!.status)
        assertEquals(listOf(id), retried)
        assertEquals(setOf(file.name, sidecar.name), file.parentFile!!.list()!!.toSet())
    }

    private suspend fun extraction(id: String, captureId: String, mediaId: String?, kind: ExtractionKind, text: String) =
        db.cardDao().upsertExtraction(ExtractionEntity(id, captureId, mediaId, kind, text, "GEMINI", "m", null, 1))

    @Test
    fun rereadImages_setsOcrAndDiagramAsideKeepsTranscriptAndQueues() = runBlocking {
        val id = repo.importCapture(listOf(add("a", "image/jpeg", 10), add("b", "application/pdf", 10)), drawings = listOf(drawing()))
        val media = repo.listMedia(id)
        db.captureDao().updateCaptureStatus(id, CaptureStatus.DONE, null, 5)
        media.forEach {
            extraction("o-${it.id}", id, it.id, ExtractionKind.OCR, "old")
            extraction("d-${it.id}", id, it.id, ExtractionKind.DIAGRAM, "flowchart TD\nA-->B")
        }
        extraction("t", id, null, ExtractionKind.TRANSCRIPT, "voice")
        queued.clear()

        assertTrue(repo.rereadImages(id))

        val after = db.cardDao().getExtractions(id)
        assertEquals(setOf("t"), after.filter { it.kind == ExtractionKind.TRANSCRIPT }.map { it.id }.toSet())
        assertEquals(emptyList<ExtractionEntity>(), after.filter { it.kind == ExtractionKind.OCR || it.kind == ExtractionKind.DIAGRAM })
        assertEquals(3, after.count { it.kind == ExtractionKind.OCR_PREVIOUS })
        assertEquals(3, after.count { it.kind == ExtractionKind.DIAGRAM_PREVIOUS })
        assertEquals(CaptureStatus.QUEUED, db.captureDao().getCapture(id)!!.status)
        assertEquals(listOf(id), retried)
        assertEquals(3, repo.listMedia(id).size)
    }

    @Test
    fun rereadImages_keepsTheOldReadingWhenTheNewRunFailsAndWhenRereadAgain() = runBlocking {
        val id = repo.importCapture(listOf(add("a", "image/jpeg", 10)))
        val media = repo.listMedia(id).single()
        extraction("o", id, media.id, ExtractionKind.OCR, "old text")
        extraction("d", id, media.id, ExtractionKind.DIAGRAM, "flowchart TD\nA-->B")

        assertTrue(repo.rereadImages(id))
        // The run fails (model missing): nothing was saved. The user presses Relire again.
        db.captureDao().updateCaptureStatus(id, CaptureStatus.FAILED, "Model not installed", 7)
        assertTrue(repo.rereadImages(id))

        val after = db.cardDao().getExtractions(id)
        assertEquals(setOf(ExtractionKind.OCR_PREVIOUS, ExtractionKind.DIAGRAM_PREVIOUS), after.map { it.kind }.toSet())
        assertEquals("old text", after.first { it.kind == ExtractionKind.OCR_PREVIOUS }.text)
    }

    @Test
    fun savingTheNewReadingDropsThePreviousOne() = runBlocking {
        val id = repo.importCapture(listOf(add("a", "image/jpeg", 10)))
        val media = repo.listMedia(id).single()
        extraction("o", id, media.id, ExtractionKind.OCR, "old text")
        extraction("d", id, media.id, ExtractionKind.DIAGRAM, "flowchart TD\nA-->B")
        assertTrue(repo.rereadImages(id))

        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(context.filesDir, db.captureDao(), db.cardDao())
        store.saveImageContent(id, media.id, dev.pfongkye.ideas.ai.ImageContent("new text", null, "p", "m"), null)

        val after = db.cardDao().getExtractions(id)
        assertEquals(listOf(ExtractionKind.OCR), after.map { it.kind })
        assertEquals("new text", after.single().text)
    }

    @Test
    fun rereadImages_withoutVisualMediaChangesNothing() = runBlocking {
        TestProvider.files["n.txt"] = "text/plain" to ByteArray(3) { 65 }
        val id = repo.importCapture(emptyList(), sharedText = "hello")
        db.captureDao().updateCaptureStatus(id, CaptureStatus.DONE, null, 5)
        extraction("t", id, null, ExtractionKind.TRANSCRIPT, "voice")

        assertFalse(repo.rereadImages(id))

        assertEquals(CaptureStatus.DONE, db.captureDao().getCapture(id)!!.status)
        assertEquals(listOf("t"), db.cardDao().getExtractions(id).map { it.id })
        assertTrue(retried.isEmpty())
    }

    @Test
    fun rereadImages_thenRefreshKeepsEditedFieldsAndResolvedQuestions() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        val media = repo.listMedia(id).single()
        val cards = CardRepository(db, db.cardDao())
        db.cardDao().insertDraftAsCard(
            CardEntity("c1", "T", "S", "B", CardStatus.INBOX, 1, 1, "", "structure.v1"),
            id,
            listOf("a"),
            listOf("again?", "gone?"),
        )
        db.captureDao().updateCaptureStatus(id, CaptureStatus.DONE, null, 5)
        extraction("o", id, media.id, ExtractionKind.OCR, "old")
        cards.editText(db.cardDao().observeCard("c1").first()!!.card, "My title", "S", "B")
        val again = db.cardDao().observeCard("c1").first()!!.questions.first { it.text == "again?" }
        cards.setQuestionResolved(again.id, true)

        assertTrue(repo.rereadImages(id))
        // What the pipeline does next for a capture that already has a card.
        val redraft = dev.pfongkye.ideas.ai.IdeaDraft("Fresh", "Fresh S", "Fresh B", emptyList(), listOf("again?", "new?"), "structure.v2")
        assertTrue(db.cardDao().refreshFromDraft(id, redraft, 9))

        val after = db.cardDao().observeCard("c1").first()!!
        assertEquals("My title", after.card.title)
        assertEquals("Fresh S", after.card.summary)
        assertEquals(listOf(true, false), after.questions.sortedBy { it.position }.map { it.resolved })
        assertEquals(CaptureStatus.QUEUED, db.captureDao().getCapture(id)!!.status)
    }

    @Test
    fun stop_failsAProcessingCaptureWithTheStoppedError() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        db.captureDao().updateCaptureStatus(id, CaptureStatus.PROCESSING, null, 5)

        repo.stop(id)

        val capture = db.captureDao().getCapture(id)!!
        assertEquals(CaptureStatus.FAILED, capture.status)
        assertEquals(dev.pfongkye.ideas.ai.StoredError.encode(dev.pfongkye.ideas.ai.StoredError.STOPPED), capture.error)
    }

    @Test
    fun stop_leavesAFinishedCaptureAlone() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        db.captureDao().updateCaptureStatus(id, CaptureStatus.DONE, null, 5)

        repo.stop(id)

        val capture = db.captureDao().getCapture(id)!!
        assertEquals(CaptureStatus.DONE, capture.status)
        assertNull(capture.error)
    }

    @Test
    fun aStoppedRunThatUnwindsLateWritesNeitherDoneNorACard() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(context.filesDir, db.captureDao(), db.cardDao())
        store.setStatus(id, CaptureStatus.PROCESSING, null)
        repo.stop(id)

        val draft = dev.pfongkye.ideas.ai.IdeaDraft("T", "S", "B", emptyList(), emptyList(), "structure.v1")
        assertFalse(store.createCard(id, draft))
        store.setStatus(id, CaptureStatus.DONE, null)

        assertFalse(store.hasCard(id))
        assertEquals(CaptureStatus.FAILED, db.captureDao().getCapture(id)!!.status)
    }

    @Test
    fun aRetryAfterStopCanFinishNormally() = runBlocking {
        val id = repo.importCapture(emptyList(), drawings = listOf(drawing()))
        val store = dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore(context.filesDir, db.captureDao(), db.cardDao())
        store.setStatus(id, CaptureStatus.PROCESSING, null)
        repo.stop(id)
        // The next run sets PROCESSING first, as the pipeline does.
        store.setStatus(id, CaptureStatus.PROCESSING, null)

        val draft = dev.pfongkye.ideas.ai.IdeaDraft("T", "S", "B", emptyList(), emptyList(), "structure.v1")
        assertTrue(store.createCard(id, draft))
        store.setStatus(id, CaptureStatus.DONE, null)

        assertEquals(CaptureStatus.DONE, db.captureDao().getCapture(id)!!.status)
    }
}
