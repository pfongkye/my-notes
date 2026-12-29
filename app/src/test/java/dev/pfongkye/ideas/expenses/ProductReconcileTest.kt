package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ProductReconcileTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private val dao get() = db.expenseDao()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = ExpenseRepository(dao) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private fun line(name: String, price: Long) = ReceiptLine(name, ReceiptQuantity(1000), price, price)

    private fun expense(day: Long) = ExpenseEntity(amountMinor = 1, currency = "EUR", categoryId = null, title = "Shop", dateDay = day, createdAt = 1)

    @Test
    fun typoLinksToExistingProductAndLearnsAlias() = runBlocking {
        repo.save(expense(20000), listOf(line("GALBANI MASCARPONE", 300)))
        repo.save(expense(20007), listOf(line("GALBANI MASCARPQNE", 310)))
        assertEquals(1, dao.products().size)
        val id = dao.products().single().id
        assertEquals(id, dao.aliasTarget("galbani mascarpqne"))
        // The next receipt with the same typo matches exactly, whatever its price.
        repo.save(expense(20014), listOf(line("GALBANI MASCARPQNE", 900)))
        assertEquals(1, dao.products().size)
    }

    @Test
    fun midRangeIsNotLinkedSilently() = runBlocking {
        repo.save(expense(20000), listOf(line("GALBANI MASCARPONE", 300)))
        repo.save(expense(20007), listOf(line("MASCARPONE", 300)))
        assertEquals(2, dao.products().size)
        assertEquals(setOf("galbani mascarpone", "mascarpone"), dao.products().map { it.normalisedKey }.toSet())
    }

    @Test
    fun laitDemiEcremeAndEntierStaySeparate() = runBlocking {
        repo.save(expense(20000), listOf(line("Lait demi-écrémé", 110)))
        repo.save(expense(20007), listOf(line("Lait entier", 105)))
        assertEquals(2, dao.products().size)
        assertTrue(repo.suggestionsFor(listOf(line("Lait entier", 105))).isEmpty())
    }

    @Test
    fun suggestionIsOfferedThenAccepted() = runBlocking {
        repo.save(expense(20000), listOf(line("GALBANI MASCARPONE", 300)))
        val id = dao.products().single().id
        val ask = repo.suggestionsFor(listOf(line("MASCARPONE", 300), null))
        assertEquals(listOf(ProductSuggestion("mascarpone", id, "GALBANI MASCARPONE")), ask)

        assertTrue(repo.acceptSuggestion("mascarpone", id))
        assertTrue(repo.suggestionsFor(listOf(line("MASCARPONE", 300))).isEmpty())
        repo.save(expense(20007), listOf(line("MASCARPONE", 300)))
        assertEquals(1, dao.products().size)
        assertEquals(id, dao.aliasTarget("mascarpone"))
    }

    @Test
    fun rejectedSuggestionChangesNothing() = runBlocking {
        repo.save(expense(20000), listOf(line("GALBANI MASCARPONE", 300)))
        // Reject is a sheet-only decision: the line is saved as its own product and nothing is linked.
        repo.save(expense(20007), listOf(line("MASCARPONE", 300)))
        assertEquals(2, dao.products().size)
        assertFalse(repo.acceptSuggestion("mascarpone", 999))
    }
}
