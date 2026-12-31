package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.EmbeddingVector
import dev.pfongkye.ideas.data.ExpenseEmbeddingEntity
import dev.pfongkye.ideas.data.VectorSearch
import dev.pfongkye.ideas.embedding.VectorCodec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Random

/** Measures the cost of searching thousands of expense vectors. The numbers are printed, the bounds are loose on purpose. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseSearchPerformanceTest {
    private val f = ExpenseSearchFixture()

    @After
    fun tearDown() = f.close()

    private fun randomBytes(random: Random, dim: Int): ByteArray =
        VectorCodec.encode(FloatArray(dim) { random.nextFloat() - 0.5f })!!

    private fun scan(count: Int, dim: Int): Long {
        val random = Random(42)
        val vectors = List(count) { EmbeddingVector("EXPENSE:$it", dim, randomBytes(random, dim)) }
        val query = FloatArray(dim) { random.nextFloat() - 0.5f }
        VectorSearch.nearest(query, vectors.asSequence(), null, minScore = -1f) // warm-up, twice: the JIT needs it
        VectorSearch.nearest(query, vectors.asSequence(), null, minScore = -1f)
        val start = System.nanoTime()
        val hits = VectorSearch.nearest(query, vectors.asSequence(), null, minScore = -1f)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(50, hits.size)
        println("PERF nearest over $count vectors of $dim numbers: $ms ms")
        return ms
    }

    @Test
    fun nearestOver5000Vectors_of384Numbers_isFast() {
        assertTrue(scan(5000, 384) < 100)
    }

    @Test
    fun nearestOver5000Vectors_of768Numbers_isFast() {
        assertTrue(scan(5000, 768) < 100)
    }

    @Test
    fun loading5000Rows_fromRoom() = runBlocking {
        val dao = f.db.expenseDao()
        val random = Random(7)
        // The rows are read only while their expense exists, so the expenses are made first.
        val ids = (1..5000).map { dao.upsertExpense(dev.pfongkye.ideas.data.ExpenseEntity(amountMinor = 100, currency = "EUR", categoryId = null, title = "e$it", dateDay = it.toLong(), createdAt = 1)) }
        f.db.expenseEmbeddingDao().putAll(ids.map { ExpenseEmbeddingEntity(EmbeddingKind.EXPENSE, it, "device|m", 384, randomBytes(random, 384), "h$it", 1) })
        f.db.expenseEmbeddingDao().vectors("device|m") // warm-up
        val start = System.nanoTime()
        val rows = f.db.expenseEmbeddingDao().vectors("device|m")
        val ms = (System.nanoTime() - start) / 1_000_000
        println("PERF vectors() read of ${rows.size} rows of 384 numbers from Room: $ms ms")
        assertEquals(5000, rows.size)
        assertTrue("took $ms ms", ms < 2000)
    }
}
