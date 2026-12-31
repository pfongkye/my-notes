package dev.pfongkye.ideas.expenses.imports

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptImporterTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: IdeasDatabase
    private lateinit var store: ReceiptStore
    private lateinit var repo: ExpenseRepository
    private lateinit var importer: ReceiptImporter
    private val queued = mutableListOf<String>()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        store = ReceiptStore(tmp.newFolder("receipts"))
        repo = ExpenseRepository(db.expenseDao(), store) { "EUR" }
        importer = ReceiptImporter(repo, store, { queued += it })
    }

    @After
    fun tearDown() = db.close()

    private fun files() = store.dir.listFiles().orEmpty().size

    @Test
    fun singlePdfBecomesAPendingReceiptWithItsHashAndIsQueued() = runBlocking {
        val summary = importer.import(listOf(FakeSource("ticket.pdf", "application/pdf", pdfBytes("a"))), ImportDedup.LIVE_ONLY)
        assertEquals(ImportSummary(imported = 1), summary)
        val pending = db.expenseDao().runningPendingReceipts().single()
        assertEquals(PendingReceiptState.RUNNING, pending.state)
        assertEquals(64, pending.contentHash!!.length)
        assertEquals(listOf(pending.id), queued)
        assertNotNull(store.file(pending.receiptPath))
        assertTrue(repo.wasImported(pending.contentHash))
    }

    @Test
    fun aFailureAfterThePendingRowExistsKeepsTheFileTheRowPointsTo() = runBlocking {
        val failing = ReceiptImporter(repo, store, { error("queue is down") })
        val out = failing.importOne(FakeSource("a.pdf", "application/pdf", pdfBytes("a")), ImportDedup.LIVE_ONLY)
        assertEquals(ImportOutcome.FAILED, out)
        val pending = db.expenseDao().runningPendingReceipts().single()
        assertNotNull(store.file(pending.receiptPath))
        assertEquals(1, files())
    }

    @Test
    fun severalFilesAreAllImported() = runBlocking {
        val summary = importer.import(
            listOf(
                FakeSource("a.pdf", "application/pdf", pdfBytes("a")),
                FakeSource("b.jpg", "image/jpeg", imageBytes("b")),
                FakeSource("c", "application/x-pdf", pdfBytes("c")),
            ),
            ImportDedup.LIVE_ONLY,
        )
        assertEquals(ImportSummary(imported = 3), summary)
        assertEquals(3, queued.size)
        assertEquals(3, files())
    }

    @Test
    fun unsupportedTypesAreSkippedAndKeepNoFile() = runBlocking {
        val summary = importer.import(
            listOf(
                FakeSource("notes.txt", "text/plain", "hello".toByteArray()),
                FakeSource("pic.gif", "image/gif", imageBytes("g")),
                FakeSource("fake.pdf", "application/pdf", "not a pdf".toByteArray()),
            ),
            ImportDedup.LIVE_ONLY,
        )
        assertEquals(ImportSummary(unsupported = 3), summary)
        assertEquals(0, files())
        assertTrue(queued.isEmpty())
    }

    @Test
    fun theSameFileTwiceIsADuplicateAndItsTemporaryCopyIsDeleted() = runBlocking {
        val first = importer.import(listOf(FakeSource("a.pdf", "application/pdf", pdfBytes("same"))), ImportDedup.LIVE_ONLY)
        val second = importer.import(listOf(FakeSource("copy of a.pdf", "application/pdf", pdfBytes("same"))), ImportDedup.LIVE_ONLY)
        assertEquals(1, first.imported)
        assertEquals(ImportSummary(duplicates = 1), second)
        assertEquals(1, files())
        assertEquals(1, queued.size)
    }

    @Test
    fun sameFileTwiceInOneShareImportsOnce() = runBlocking {
        val s = FakeSource("a.pdf", "application/pdf", pdfBytes("twice"))
        assertEquals(ImportSummary(imported = 1, duplicates = 1), importer.import(listOf(s, s), ImportDedup.LIVE_ONLY))
    }

    @Test
    fun aDiscardedReceiptCanBeSharedAgainButNotFoundAgainByTheFolder() = runBlocking {
        val bytes = pdfBytes("discarded")
        importer.import(listOf(FakeSource("a.pdf", "application/pdf", bytes)), ImportDedup.LIVE_ONLY)
        val id = db.expenseDao().runningPendingReceipts().single().id
        db.expenseDao().deletePendingReceipt(id)
        assertEquals(ImportSummary(duplicates = 1), importer.import(listOf(FakeSource("a.pdf", "application/pdf", bytes)), ImportDedup.REMEMBERED))
        assertEquals(ImportSummary(imported = 1), importer.import(listOf(FakeSource("a.pdf", "application/pdf", bytes)), ImportDedup.LIVE_ONLY))
    }

    @Test
    fun aFileOverTheLimitFailsAndKeepsNothing() = runBlocking {
        val big = ByteArray(14 * 1024 * 1024 + 1) { 1 }
        val summary = importer.import(listOf(FakeSource("big.jpg", "image/jpeg", big)), ImportDedup.LIVE_ONLY)
        assertEquals(ImportSummary(failed = 1), summary)
        assertEquals(0, files())
        assertTrue(queued.isEmpty())
    }

    @Test
    fun aSourceThatCannotBeOpenedFailsAndTheOthersStillImport() = runBlocking {
        val summary = importer.import(
            listOf(FakeSource("gone.pdf", "application/pdf", pdfBytes("x"), failOpen = true), FakeSource("ok.pdf", "application/pdf", pdfBytes("ok"))),
            ImportDedup.LIVE_ONLY,
        )
        assertEquals(ImportSummary(imported = 1, failed = 1), summary)
        assertEquals(1, files())
    }

    @Test
    fun theTypeCanComeFromTheFileNameWhenTheProviderGivesNone() = runBlocking {
        val summary = importer.import(listOf(FakeSource("ticket.PDF", "application/octet-stream", pdfBytes("n")), FakeSource("x.png", null, imageBytes("n"))), ImportDedup.LIVE_ONLY)
        assertEquals(2, summary.imported)
    }
}
