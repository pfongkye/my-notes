package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.PendingReceiptState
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
import java.io.File
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PendingReceiptTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var db: IdeasDatabase
    private lateinit var store: ReceiptStore
    private lateinit var repo: ExpenseRepository
    private val today = LocalDate.of(2026, 12, 23)
    private val text = "Monoprix\nTOTAL TTC 12,30\n22/12/2026"

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        store = ReceiptStore(tmp.newFolder("receipts"))
        repo = ExpenseRepository(db.expenseDao(), store) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private fun receiptFile(name: String = "a.jpg", ageMs: Long = 0): String {
        val f = File(store.dir, name)
        f.writeText("x")
        f.setLastModified(System.currentTimeMillis() - ageMs)
        return name
    }

    private class Reader(val answer: () -> ImageContent) : ImageReader {
        var calls = 0
        override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
            calls++
            return answer()
        }
    }

    private fun runner(reader: ImageReader, done: MutableList<PendingReceipt> = mutableListOf(), failed: MutableList<PendingReceipt> = mutableListOf()) =
        ReceiptAnalysisRunner(repo, ReceiptAnalyser({ reader }, { "fr" }), { today }, { done += it }, { failed += it })

    @Test
    fun pendingReceiptIsNeverSweptButAnUnreferencedFileIs() = runBlocking {
        val kept = receiptFile("pending.jpg", ageMs = 3 * 24 * 3600_000L)
        val orphan = receiptFile("orphan.jpg", ageMs = 3 * 24 * 3600_000L)
        repo.createPending(kept)
        repo.sweepReceipts()
        assertNotNull(store.file(kept))
        assertNull(store.file(orphan))
    }

    @Test
    fun runningBecomesDoneWithTheDraft() = runBlocking {
        val p = repo.createPending(receiptFile())
        assertEquals(PendingReceiptState.RUNNING, repo.pending(p.id)!!.state)
        val done = mutableListOf<PendingReceipt>()
        assertEquals(ReceiptAnalysisRunner.Result.DONE, runner(Reader { ImageContent(text, null, "t", "m") }, done).run(p.id))
        val row = repo.pending(p.id)!!
        assertEquals(PendingReceiptState.DONE, row.state)
        assertEquals(1230L, row.draft!!.amountMinor)
        assertEquals("Monoprix", row.draft!!.title)
        assertEquals(LocalDate.of(2026, 12, 22), row.draft!!.date)
        assertEquals(listOf(p.id), done.map { it.id })
        assertEquals(1, repo.observePending().first().size)
    }

    @Test
    fun runningBecomesFailedWithTheProblem() = runBlocking {
        val p = repo.createPending(receiptFile())
        val failed = mutableListOf<PendingReceipt>()
        assertEquals(ReceiptAnalysisRunner.Result.FAILED, runner(Reader { throw AiException.Network(RuntimeException()) }, failed = failed).run(p.id))
        val row = repo.pending(p.id)!!
        assertEquals(PendingReceiptState.FAILED, row.state)
        assertEquals(ReceiptProblem.NETWORK, row.problem)
        assertEquals(1, failed.size)
    }

    @Test
    fun blockedOrKeylessReaderFailsWithoutAnyCall() = runBlocking {
        fun outcome(e: AiException): ReceiptProblem? = runBlocking {
            val p = repo.createPending(receiptFile("${System.nanoTime()}.jpg"))
            var reads = 0
            val analyser = ReceiptAnalyser({ throw e }, { null })
            ReceiptAnalysisRunner(repo, analyser, { today }).run(p.id)
            assertEquals(0, reads)
            repo.pending(p.id)!!.problem
        }
        assertEquals(ReceiptProblem.BLOCKED, outcome(AiException.CloudBlocked("on-device only")))
        assertEquals(ReceiptProblem.NO_KEY, outcome(AiException.MissingApiKey(dev.pfongkye.ideas.ai.Provider.GEMINI)))
    }

    @Test
    fun missingFileAndUnexpectedErrorsFailAsOther() = runBlocking {
        val gone = repo.createPending("gone.jpg")
        runner(Reader { ImageContent(text, null, "t", "m") }).run(gone.id)
        assertEquals(ReceiptProblem.OTHER, repo.pending(gone.id)!!.problem)
        val p = repo.createPending(receiptFile())
        runner(Reader { throw IllegalStateException("boom") }).run(p.id)
        assertEquals(ReceiptProblem.OTHER, repo.pending(p.id)!!.problem)
    }

    @Test
    fun aFinishedOrDiscardedDraftIsNotReadAgain() = runBlocking {
        val reader = Reader { ImageContent(text, null, "t", "m") }
        val p = repo.createPending(receiptFile())
        runner(reader).run(p.id)
        assertEquals(ReceiptAnalysisRunner.Result.SKIPPED, runner(reader).run(p.id))
        assertEquals(ReceiptAnalysisRunner.Result.SKIPPED, runner(reader).run("unknown"))
        assertEquals(1, reader.calls)
    }

    @Test
    fun retryPutsAFailedDraftBackToRunning() = runBlocking {
        val p = repo.createPending(receiptFile())
        repo.markFailed(p.id, ReceiptProblem.NETWORK)
        assertTrue(repo.markRunning(p.id))
        val row = repo.pending(p.id)!!
        assertEquals(PendingReceiptState.RUNNING, row.state)
        assertNull(row.problem)
        assertEquals(listOf(p.id), repo.runningPendingIds())
        assertFalse(repo.markRunning("unknown"))
    }

    @Test
    fun completeLeavesTheExpenseReferencingTheFile() = runBlocking {
        repo.ensureSeeded()
        val name = receiptFile()
        val p = repo.createPending(name)
        repo.markDone(p.id, ExpenseDraft(amountMinor = 500, title = "Shop"))
        repo.completePending(p.id, ExpenseEntity(amountMinor = 500, currency = "EUR", categoryId = null, title = "Shop", dateDay = today.toEpochDay(), receiptPath = name, createdAt = 1))
        assertNull(repo.pending(p.id))
        assertEquals(listOf(name), db.expenseDao().receiptPaths())
        repo.sweepReceipts(0)
        assertNotNull(store.file(name))
    }

    @Test
    fun finishingADiscardedDraftDoesNotBringItBack() = runBlocking {
        val p = repo.createPending(receiptFile())
        repo.discardPending(p.id)
        assertNull(repo.markDone(p.id, ExpenseDraft(amountMinor = 1)))
        assertNull(repo.markFailed(p.id, ReceiptProblem.OTHER))
        assertFalse(repo.markRunning(p.id))
        assertNull(repo.pending(p.id))
    }

    @Test
    fun receiptNotificationIsSkippedWithoutPermission() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app).denyPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val notifier = ExpenseNotifier(app)
        assertFalse(notifier.notifyReceiptReady("id", "Shop"))
        assertFalse(notifier.notifyReceiptFailed("id", "x"))
    }

    @Test
    fun discardRemovesTheFileUnlessAnExpenseUsesIt() = runBlocking {
        val a = receiptFile("a.jpg")
        val pa = repo.createPending(a)
        repo.discardPending(pa.id)
        assertNull(repo.pending(pa.id))
        assertNull(store.file(a))
        val b = receiptFile("b.jpg")
        val pb = repo.createPending(b)
        repo.save(ExpenseEntity(amountMinor = 1, currency = "EUR", categoryId = null, title = "x", dateDay = 1, receiptPath = b, createdAt = 1))
        repo.discardPending(pb.id)
        assertNotNull(store.file(b))
    }

    @Test
    fun deleteAllClearsPendingRows() = runBlocking {
        repo.createPending(receiptFile())
        repo.deleteAll()
        assertTrue(repo.observePending().first().isEmpty())
    }

    @Test
    fun prefilledFormComesFromTheDraft() {
        val pending = PendingReceipt(
            "id", "a.jpg", PendingReceiptState.DONE,
            draft = ExpenseDraft(amountMinor = 1230, title = "Monoprix", quantity = 2, categoryKey = "Groceries", date = today),
        )
        val form = pending.toPrefilledForm { if (it == "Groceries") 7L else null }
        assertEquals(1230L, form.amountMinor)
        assertEquals("Monoprix", form.title)
        assertEquals(2, form.quantity)
        assertEquals(7L, form.categoryId)
        assertEquals(today, form.date)
        assertEquals("a.jpg", form.receiptPath)
        val own = pending.copy(draft = pending.draft!!.copy(categoryId = 3)).toPrefilledForm { 7L }
        assertEquals(3L, own.categoryId)
        val failed = PendingReceipt("id", "a.jpg", PendingReceiptState.FAILED, ReceiptProblem.NETWORK).toPrefilledForm()
        assertNull(failed.amountMinor)
    }

    @Test
    fun pendingDraftKeepsItsLines_untilSavedWithTheExpense() = runBlocking {
        val name = receiptFile()
        val p = repo.createPending(name)
        val line = ReceiptLine("KIWI JAUNE PIECE", ReceiptQuantity.count(6), 50, 300)
        val done = repo.markDone(p.id, ExpenseDraft(amountMinor = 300, title = "Shop"), listOf(line))
        assertEquals(listOf(line), done?.lines)
        assertEquals(listOf(line), repo.pending(p.id)?.lines)
        assertEquals(listOf(line), repo.observePending().first().single().lines)
        val expense = ExpenseEntity(amountMinor = 300, currency = "EUR", categoryId = null, title = "Shop", dateDay = today.toEpochDay(), receiptPath = name, createdAt = 1)
        repo.completePending(p.id, expense, listOf(line))
        assertNull(repo.pending(p.id))
        assertTrue(db.query("SELECT COUNT(*) FROM pending_receipt_line", null).use { it.moveToFirst() && it.getInt(0) == 0 })
        val id = db.query("SELECT id FROM expense", null).use { c -> c.moveToFirst(); c.getLong(0) }
        assertEquals(listOf(line), repo.linesOf(id))
    }

    @Test
    fun discardingTheDraftRemovesItsLines() = runBlocking {
        val p = repo.createPending(receiptFile())
        repo.markDone(p.id, ExpenseDraft(amountMinor = 1), listOf(ReceiptLine("A", ReceiptQuantity.count(1), 1, 1)))
        repo.discardPending(p.id)
        assertTrue(db.query("SELECT COUNT(*) FROM pending_receipt_line", null).use { it.moveToFirst() && it.getInt(0) == 0 })
    }

    @Test
    fun aSecondReadingReplacesThePendingLines() = runBlocking {
        val p = repo.createPending(receiptFile())
        val first = ReceiptLine("A", ReceiptQuantity.count(1), 100, 100)
        val second = ReceiptLine("B", ReceiptQuantity.count(1), 200, 200)
        val draft = ExpenseDraft(amountMinor = 300)
        repo.markDone(p.id, draft, listOf(first))
        repo.markRunning(p.id)
        assertTrue(repo.pending(p.id)!!.lines.isEmpty())
        repo.markDone(p.id, draft, listOf(second))
        assertEquals(listOf(second), repo.pending(p.id)!!.lines)
        assertEquals(listOf(second), repo.observePending().first().single().lines)
    }

    @Test
    fun aRereadThatFindsNoProductKeepsThePreviousOnes() = runBlocking {
        val p = repo.createPending(receiptFile())
        val first = ReceiptLine("A", ReceiptQuantity.count(1), 100, 100)
        repo.markDone(p.id, ExpenseDraft(amountMinor = 100), listOf(first))
        assertTrue(repo.markRunning(p.id))
        // Running: the screen shows no draft, but the stored products are still there.
        assertEquals(1, db.expenseDao().pendingLines(p.id).size)
        // The text has a total and no product line.
        assertEquals(ReceiptAnalysisRunner.Result.DONE, runner(Reader { ImageContent(text, null, "t", "m") }).run(p.id))
        assertEquals(1230L, repo.pending(p.id)!!.draft!!.amountMinor)
        assertEquals(listOf(first), repo.pending(p.id)!!.lines)
    }

    private suspend fun savedExpense(name: String, vararg lines: ReceiptLine): Long {
        repo.save(ExpenseEntity(amountMinor = 300, currency = "EUR", categoryId = null, title = "Shop", dateDay = today.toEpochDay(), receiptPath = name, createdAt = 1), lines.toList())
        return db.query("SELECT id FROM expense", null).use { c -> c.moveToFirst(); c.getLong(0) }
    }

    private val itemsText = "Monoprix\nKIWI 1,50\nPOMME 2,00\nTOTAL TTC 3,50\n22/12/2026"

    @Test
    fun expenseRereadReplacesTheProductsWhenTheReceiptHasSome() = runBlocking {
        val old = ReceiptLine("OLD", ReceiptQuantity.count(1), 300, 300)
        val id = savedExpense(receiptFile(), old)
        val result = ExpenseRereadRunner(repo, ReceiptAnalyser({ Reader { ImageContent(itemsText, null, "t", "m") } }, { "fr" }), { today }).run(id)
        val lines = repo.linesOf(id)
        assertEquals(ExpenseRereadRunner.Result.REPLACED, result)
        assertTrue(lines.isNotEmpty())
        assertFalse(lines.contains(old))
        // The fields the user saved are not touched.
        val row = repo.expense(id)!!
        assertEquals(300L, row.amountMinor)
        assertEquals("Shop", row.title)
    }

    @Test
    fun expenseRereadKeepsTheProductsWhenTheReceiptHasNone() = runBlocking {
        val old = ReceiptLine("OLD", ReceiptQuantity.count(1), 300, 300)
        val id = savedExpense(receiptFile(), old)
        val result = ExpenseRereadRunner(repo, ReceiptAnalyser({ Reader { ImageContent(text, null, "t", "m") } }, { "fr" }), { today }).run(id)
        assertEquals(ExpenseRereadRunner.Result.UNCHANGED, result)
        assertEquals(listOf(old), repo.linesOf(id))
    }

    @Test
    fun expenseRereadFailureAndMissingExpenseChangeNothing() = runBlocking {
        val old = ReceiptLine("OLD", ReceiptQuantity.count(1), 300, 300)
        val id = savedExpense(receiptFile(), old)
        val failing = ReceiptAnalyser({ Reader { throw AiException.Network(RuntimeException()) } }, { "fr" })
        assertEquals(ExpenseRereadRunner.Result.FAILED, ExpenseRereadRunner(repo, failing, { today }).run(id))
        assertEquals(listOf(old), repo.linesOf(id))
        assertEquals(ExpenseRereadRunner.Result.SKIPPED, ExpenseRereadRunner(repo, failing, { today }).run(999))
    }
}
