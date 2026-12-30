package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.embedding.RunOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseEmbeddingRunnerTest {
    private val f = ExpenseSearchFixture()
    private val embedder = ConceptEmbedder()
    private val model = "device|m1"
    private val dao get() = f.db.expenseEmbeddingDao()

    @After
    fun tearDown() = f.close()

    private fun runner(batchSize: Int = 2) = ExpenseEmbeddingRunner(f.db, now = { 100 }, batchSize = batchSize)

    private suspend fun run(model: String = this.model, r: ExpenseEmbeddingRunner = runner(), isPaused: () -> Boolean = { false }) =
        r.run(model, embedder, isPaused)

    @Test
    fun indexingASavedExpense_createsARow() = runBlocking {
        val id = f.expense("Starbucks")
        assertEquals(1, runner().pending(model).size)
        assertEquals(RunOutcome.Done(1), run())
        val row = dao.hashes(model).single()
        assertEquals(EmbeddingKind.EXPENSE, row.kind)
        assertEquals(id, row.refId)
        assertEquals(listOf("EXPENSE:$id"), dao.vectors(model).map { it.cardId })
        assertEquals(0, runner().pending(model).size)
    }

    @Test
    fun editingTheTitle_reEmbedsOnlyThatDocument() = runBlocking {
        val a = f.expense("Starbucks")
        f.expense("Carrefour")
        run()
        embedder.texts.clear()
        f.update(a, "Espresso bar")
        assertEquals(RunOutcome.Done(1), run())
        assertEquals(listOf("Espresso bar"), embedder.texts)
    }

    @Test
    fun anIncrementalRun_embedsNothingWhenNothingChanged() = runBlocking {
        f.expense("Starbucks")
        f.draft("CB CARREFOUR")
        run()
        val calls = embedder.batches
        assertEquals(RunOutcome.Done(0), run())
        assertEquals(calls, embedder.batches)
    }

    @Test
    fun amountAndDateChanges_doNotReEmbed() = runBlocking {
        val id = f.expense("Starbucks", amount = 300, day = 1)
        run()
        f.db.expenseDao().updateExpense(f.db.expenseDao().expense(id)!!.copy(amountMinor = 999, dateDay = 5))
        assertEquals(0, runner().pending(model).size)
    }

    @Test
    fun deletingAnExpense_removesItsRowAfterARun_andNeverShowsInVectors() = runBlocking {
        val a = f.expense("Starbucks", lines = listOf("latte"))
        f.expense("Carrefour")
        run()
        assertEquals(2, dao.vectors(model).size)
        f.db.expenseDao().deleteExpense(f.db.expenseDao().expense(a)!!)
        // Before the sweep the row exists but is not returned.
        assertEquals(2, dao.hashes(model).size)
        assertEquals(1, dao.vectors(model).size)
        run()
        assertEquals(1, dao.hashes(model).size)
        assertEquals(1, dao.countDone(model))
    }

    @Test
    fun aDraftThatIsNoLongerPending_isSweptAway() = runBlocking {
        val id = f.draft("CB CARREFOUR")
        run()
        assertEquals(1, dao.vectors(model).size)
        f.db.bankDao().update(f.db.bankDao().drafts().single().copy(state = dev.pfongkye.ideas.data.BankTxState.DISMISSED))
        assertEquals(0, dao.vectors(model).size)
        run()
        assertEquals(0, dao.hashes(model).size)
        assertTrue(id > 0)
    }

    @Test
    fun aModelChange_makesEveryDocumentPending_andTheNewRowsReplaceTheOld() = runBlocking {
        f.expense("Starbucks")
        f.expense("Carrefour")
        f.draft("CB SNCF")
        run("device|m1")
        assertEquals(0, runner().pending("device|m1").size)
        assertEquals(3, runner().pending("device|m2").size)
        assertEquals(RunOutcome.Done(3), run("device|m2"))
        assertEquals(listOf("device|m2"), dao.modelIds())
        assertEquals(0, dao.vectors("device|m1").size)
        assertEquals(3, dao.vectors("device|m2").size)
    }

    @Test
    fun reindexAll_embedsEverythingAgain() = runBlocking {
        f.expense("Starbucks")
        f.expense("Carrefour")
        run()
        embedder.texts.clear()
        val r = runner()
        r.reindexAll()
        assertEquals(2, r.countMissing(model))
        assertEquals(RunOutcome.Done(2), run(r = r))
        assertEquals(2, embedder.texts.size)
        assertEquals(0, r.countMissing(model))
    }

    @Test
    fun countMissing_countsSourcesWithoutARow() = runBlocking {
        f.expense("Starbucks")
        val milk = f.product("Milk")
        f.expense("Carrefour", lines = listOf("lait"), productIds = listOf(milk))
        f.draft("CB SNCF")
        val r = runner()
        assertEquals(4, r.countMissing(model))
        run(r = r)
        assertEquals(0, r.countMissing(model))
        f.expense("New")
        assertEquals(1, r.countMissing(model))
    }

    @Test
    fun pause_stopsBetweenBatches_andTheNextRunGoesOn() = runBlocking {
        repeat(5) { f.expense("Shop $it") }
        var paused = false
        embedder.onBatch = { if (it == 1) paused = true }
        assertEquals(RunOutcome.Paused(2), run(isPaused = { paused }))
        assertEquals(2, dao.countDone(model))
        paused = false
        assertEquals(RunOutcome.Done(3), run())
        assertEquals(5, dao.countDone(model))
    }

    @Test
    fun aDocumentWithoutText_isStoredAsAMarker_andNotSentAgain() = runBlocking {
        f.expense("  ")
        run()
        assertEquals(0, embedder.texts.size)
        val row = dao.hashes(model).single()
        assertEquals(1, dao.countDone(model))
        assertEquals(0, dao.vectors(model).size)
        assertEquals(0, runner().pending(model).size)
        assertTrue(row.textHash.isNotEmpty())
    }

    @Test
    fun theGate_skipsTheRunWhenNotAllowed() = runBlocking {
        f.expense("Starbucks")
        var allowed = false
        val gated = GatedEmbeddingPass({ allowed }, runner())
        assertEquals(RunOutcome.Done(0), gated.run(model, embedder))
        assertEquals(0, embedder.batches)
        allowed = true
        assertEquals(RunOutcome.Done(1), gated.run(model, embedder))
    }
}
