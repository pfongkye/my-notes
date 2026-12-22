package dev.pfongkye.ideas.data

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.pipeline.ProcessingQueue
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** A document provider like Drive or Downloads: it reports any MIME type (or none) and a display name. */
class PdfTestProvider : ContentProvider() {
    class Doc(val type: String?, val name: String?, val bytes: ByteArray)

    override fun onCreate() = true
    override fun getType(uri: Uri): String? = docs[uri.lastPathSegment]?.type
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = File.createTempFile("pdf", ".bin").apply { writeBytes(docs.getValue(uri.lastPathSegment!!).bytes); deleteOnExit() }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? {
        val doc = docs[uri.lastPathSegment] ?: return null
        val columns = p ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(columns.map { if (it == OpenableColumns.SIZE) doc.bytes.size.toLong() else doc.name })
        }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        val docs = mutableMapOf<String, Doc>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfImportTest {
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var repo: CaptureRepository
    private val pdfBytes = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".toByteArray()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Robolectric.setupContentProvider(PdfTestProvider::class.java, "pdftest")
        PdfTestProvider.docs.clear()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = CaptureRepository(
            context,
            db.captureDao(),
            object : ProcessingQueue {
                override suspend fun enqueue(captureId: String) {}
                override suspend fun retry(captureId: String) {}
                override suspend fun stop(captureId: String) {}
            },
        )
    }

    @After
    fun tearDown() {
        db.close()
        File(context.filesDir, "media").deleteRecursively()
    }

    private fun doc(key: String, type: String?, name: String?, bytes: ByteArray = pdfBytes): Uri {
        PdfTestProvider.docs[key] = PdfTestProvider.Doc(type, name, bytes)
        return Uri.parse("content://pdftest/$key")
    }

    /** The path the share target and the pickers take: read metadata, plan, import. */
    private fun importAsTheAppDoes(uri: Uri): Pair<ImportPlan<Uri>, String?> = runBlocking {
        val plan = planImport(importCandidates(context, listOf(uri)))
        plan to if (plan.isEmpty) null else repo.importCapture(plan.items, plan.text)
    }

    private fun assertImportedAsPdf(uri: Uri) {
        val (plan, id) = importAsTheAppDoes(uri)
        assertEquals(0, plan.skipped)
        val media = runBlocking { repo.listMedia(id!!) }
        assertEquals(listOf(MediaKind.PDF), media.map { it.kind })
        assertTrue(media.single().relativePath.endsWith(".pdf"))
        assertEquals(CaptureType.PDF, runBlocking { db.captureDao().getCapture(id!!)!!.type })
    }

    @Test
    fun applicationPdf() = assertImportedAsPdf(doc("a", "application/pdf", "report.pdf"))

    @Test
    fun applicationXPdf() = assertImportedAsPdf(doc("b", "application/x-pdf", "report.pdf"))

    @Test
    fun mimeTypeWithParameters() = assertImportedAsPdf(doc("c", "Application/PDF; charset=binary", "report.pdf"))

    @Test
    fun octetStreamWithPdfName() = assertImportedAsPdf(doc("d", "application/octet-stream", "Facture.PDF"))

    @Test
    fun nullTypeWithPdfName() = assertImportedAsPdf(doc("e", null, "report.pdf"))

    @Test
    fun anyTypeWithPdfName() = assertImportedAsPdf(doc("f", "*/*", "report.pdf"))

    @Test
    fun octetStreamWithNoNameFallsBackToThePdfHeader() = assertImportedAsPdf(doc("g", "application/octet-stream", null))

    @Test
    fun nullTypeWithNoExtensionFallsBackToThePdfHeader() = assertImportedAsPdf(doc("h", null, "document"))

    @Test
    fun octetStreamThatIsNotAPdfIsSkippedWithTheSkippedCount() {
        val uri = doc("i", "application/octet-stream", "data.bin", "hello".toByteArray())
        val (plan, id) = importAsTheAppDoes(uri)
        assertTrue(plan.isEmpty)
        assertEquals(1, plan.skipped)
        assertNull(id)
    }

    @Test
    fun specificUnsupportedTypeIsNotOverriddenByTheName() {
        val (plan, _) = importAsTheAppDoes(doc("j", "image/gif", "scan.pdf"))
        assertTrue(plan.isEmpty)
    }

    @Test
    fun oversizePdfIsSkippedBeforeCopying() {
        val big = ByteArray((MediaFiles.MAX_IMPORT_BYTES + 1).toInt()) { 1 }
        val (plan, id) = importAsTheAppDoes(doc("k", "application/pdf", "big.pdf", big))
        assertTrue(plan.isEmpty)
        assertEquals(1, plan.skipped)
        assertNull(id)
        assertTrue(File(context.filesDir, "media").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun pdfAndImageTogetherAreMixed() = runBlocking {
        val uris = listOf(doc("l", "application/x-pdf", "a.pdf"), doc("m", "image/jpeg", "b.jpg", byteArrayOf(1, 2)))
        val plan = planImport(importCandidates(context, uris))
        assertEquals(2, plan.items.size)
        val captureId = repo.importCapture(plan.items)
        assertEquals(CaptureType.MIXED, db.captureDao().getCapture(captureId)!!.type)
    }

    @Test
    fun canonicalMimeMapping() {
        assertEquals("application/pdf", MediaFiles.canonicalMime("application/x-pdf", null))
        assertEquals("application/pdf", MediaFiles.canonicalMime(null, "x.pdf"))
        assertEquals("image/jpeg", MediaFiles.canonicalMime("application/octet-stream", "photo.JPEG"))
        assertEquals("image/gif", MediaFiles.canonicalMime("image/gif", "x.pdf"))
        assertNull(MediaFiles.canonicalMime(null, null))
    }
}
