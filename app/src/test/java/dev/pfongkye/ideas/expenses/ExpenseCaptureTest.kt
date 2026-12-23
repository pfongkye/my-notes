package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.ExpenseSource
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate

private class FakeSpeech(var result: SpeechResult, override val available: Boolean = true) : SpeechInput {
    var started = 0
    var stopped = 0

    override fun start(onResult: (SpeechResult) -> Unit) {
        started++
        onResult(result)
    }

    override fun stop() {
        stopped++
    }
}

private class FakeScanner(var result: ScanResult) : BarcodeScanner {
    override suspend fun scan(): ScanResult = result
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseCaptureTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: IdeasDatabase
    private lateinit var receipts: ReceiptStore
    private lateinit var repo: ExpenseRepository
    private val today = LocalDate.of(2025, 3, 12)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        receipts = ReceiptStore(File(tmp.root, "expenses/receipts"))
        repo = ExpenseRepository(db.expenseDao(), receipts) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private fun capture(speech: SpeechInput = FakeSpeech(SpeechResult.Text("")), scanner: BarcodeScanner = FakeScanner(ScanResult.Cancelled)) =
        ExpenseCapture(speech, scanner, repo::itemByBarcode)

    @Test
    fun voice_givesAnEditableDraft_andSavesNothing() = runBlocking {
        repo.ensureSeeded()
        var outcome: DictationOutcome? = null
        capture(FakeSpeech(SpeechResult.Text("water 1.50"))).dictate(today, emptyList()) { outcome = it }

        val heard = outcome as DictationOutcome.Heard
        assertEquals("water 1.50", heard.transcript)
        assertEquals(150L, heard.draft.amountMinor)
        assertEquals(0, db.expenseDao().sumRange(0, Long.MAX_VALUE).toInt())
    }

    @Test
    fun voice_failuresAreReported() {
        var outcome: DictationOutcome? = null
        capture(FakeSpeech(SpeechResult.Failed(SpeechFailure.NO_MATCH))).dictate(today, emptyList()) { outcome = it }
        assertEquals(DictationOutcome.Failed(SpeechFailure.NO_MATCH), outcome)
        assertFalse(capture(FakeSpeech(SpeechResult.Text("x"), available = false)).canListen)
    }

    @Test
    fun scan_unknownCodeAsksOnce_thenIsRemembered() = runBlocking {
        repo.ensureSeeded()
        val scanner = FakeScanner(ScanResult.Code("3017620422003"))
        val capture = capture(scanner = scanner)
        assertEquals(ScanOutcome.Unknown("3017620422003"), capture.scan())
        // Scanning alone stores nothing.
        assertNull(repo.itemByBarcode("3017620422003"))

        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }
        repo.save(
            ExpenseEntity(
                amountMinor = 450, currency = "EUR", categoryId = groceries.id, title = "Spread", dateDay = today.toEpochDay(),
                source = ExpenseSource.BARCODE, barcode = "3017620422003", createdAt = 1,
            ),
        )

        val known = capture.scan() as ScanOutcome.Known
        assertEquals("Spread", known.item.name)
        assertEquals(450L, known.item.lastUnitPrice)
        assertEquals(groceries.id, known.item.categoryId)
    }

    @Test
    fun scan_cancelAndFailureProduceNoDraft() = runBlocking {
        val scanner = FakeScanner(ScanResult.Cancelled)
        val capture = capture(scanner = scanner)
        assertEquals(ScanOutcome.Cancelled, capture.scan())
        scanner.result = ScanResult.Failed
        assertEquals(ScanOutcome.Failed, capture.scan())
    }

    @Test
    fun receipt_isStoredInTheFolder_andDeletedWithTheExpense() = runBlocking {
        repo.ensureSeeded()
        val name = receipts.import(ByteArrayInputStream(byteArrayOf(1, 2, 3)), "jpg")
        assertNotNull(receipts.file(name))
        val expense = ExpenseEntity(amountMinor = 900, currency = "EUR", categoryId = null, title = "Market", dateDay = today.toEpochDay(), receiptPath = name, createdAt = 1)
        repo.save(expense)
        val saved = db.expenseDao().receiptPaths()
        assertEquals(listOf(name), saved)

        // Deleting keeps the file for undo, finishing the delete removes it.
        val stored = db.expenseDao().observeRange(0, Long.MAX_VALUE).first().single()
        repo.delete(stored)
        assertNotNull(receipts.file(name))
        repo.finalizeDelete(stored)
        assertNull(receipts.file(name))
    }

    @Test
    fun receipt_replacedInAnEditIsDeleted_andSweepRemovesOrphans() = runBlocking {
        repo.ensureSeeded()
        val first = receipts.import(ByteArrayInputStream(byteArrayOf(1)), "jpg")
        repo.save(ExpenseEntity(amountMinor = 100, currency = "EUR", categoryId = null, title = "A", dateDay = today.toEpochDay(), receiptPath = first, createdAt = 1))
        val stored = db.expenseDao().observeRange(0, Long.MAX_VALUE).first().single()
        val second = receipts.import(ByteArrayInputStream(byteArrayOf(2)), "jpg")
        repo.save(stored.copy(receiptPath = second))
        assertNull(receipts.file(first))
        assertNotNull(receipts.file(second))

        val orphan = receipts.import(ByteArrayInputStream(byteArrayOf(3)), "jpg")
        // A receipt of an open sheet is young and not saved yet: the default sweep keeps it.
        repo.sweepReceipts()
        assertNotNull(receipts.file(orphan))
        repo.sweepReceipts(minAgeMs = 0)
        assertNull(receipts.file(orphan))
        assertNotNull(receipts.file(second))
    }

    @Test
    fun finishDictation_asksTheRecogniserToEndAndDeliver() {
        val speech = FakeSpeech(SpeechResult.Text(""))
        capture(speech).finishDictation()
        // The fake keeps the default: finish ends like stop.
        assertEquals(1, speech.stopped)
    }

    @Test
    fun receiptStore_refusesBigFilesAndBadNames() {
        try {
            receipts.import(ByteArrayInputStream(ByteArray(20)), "jpg", maxBytes = 10)
            org.junit.Assert.fail("expected a refusal")
        } catch (e: dev.pfongkye.ideas.data.ImportException) {
            assertTrue(receipts.dir.listFiles().orEmpty().isEmpty())
        }
        assertNull(receipts.file("../ideas.db"))
        assertNull(receipts.file("a/b.jpg"))
    }
}
