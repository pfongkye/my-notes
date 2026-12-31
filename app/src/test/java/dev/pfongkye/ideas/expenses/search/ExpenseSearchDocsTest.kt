package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.data.BankTxState
import dev.pfongkye.ideas.data.EmbeddingKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseSearchDocsTest {
    private val f = ExpenseSearchFixture()

    @After
    fun tearDown() = f.close()

    @Test
    fun expenseText_hasTitleCategoryNoteAndLines_butNotAmountOrDate() = runBlocking {
        val cat = f.category("groceries", key = "groceries")
        f.expense("Carrefour", category = cat, note = "weekly shop", day = 19876, amount = 123456, lines = listOf("Milk", "Bread"))
        val doc = ExpenseSearchDocs.load(f.db).single { it.kind == EmbeddingKind.EXPENSE }
        assertEquals("Carrefour\ngroceries\nweekly shop\nMilk\nBread", doc.text)
        assertFalse(doc.text.contains("123456") || doc.text.contains("1234") || doc.text.contains("19876"))
        assertEquals(123456L, doc.amountMinor)
        assertEquals(19876L, doc.dateDay)
        assertEquals(cat, doc.categoryId)
        assertEquals(doc.id, doc.openExpenseId)
    }

    @Test
    fun expenseText_skipsBlankParts_andCapsTheLines() = runBlocking {
        f.expense("Shop", lines = (1..60).map { "item$it" })
        val doc = ExpenseSearchDocs.load(f.db).single()
        assertEquals(1 + ExpenseSearchDocs.MAX_LINES, doc.text.lines().size)
        assertEquals("Shop\nitem1", doc.text.lines().take(2).joinToString("\n"))
    }

    @Test
    fun embeddedText_isCut() {
        val doc = ExpenseDoc(EmbeddingKind.EXPENSE, 1, "t", "", "x".repeat(3000), 0, 0, "EUR", null, 1)
        assertEquals(ExpenseEmbeddingText.MAX_CHARS, ExpenseEmbeddingText.of(doc).length)
    }

    @Test
    fun bankDraft_usesTheCleanedLabel_andOnlyPendingOnes() = runBlocking {
        f.draft("CB CARREFOUR MARKET 12/03 CARTE 4974XXXXXXXX1234", amount = 4321)
        f.draft("CB OLD SHOP", day = 19000, state = BankTxState.DISMISSED)
        val docs = ExpenseSearchDocs.load(f.db)
        val doc = docs.single()
        assertEquals(EmbeddingKind.BANK, doc.kind)
        assertEquals("CARREFOUR MARKET", doc.text)
        assertEquals(4321L, doc.amountMinor)
        assertNull(doc.openExpenseId)
    }

    @Test
    fun product_pointsAtTheLatestExpenseThatBoughtIt() = runBlocking {
        val milk = f.product("Whole milk")
        val old = f.expense("Old shop", day = 100, lines = listOf("MILK 1L"), productIds = listOf(milk))
        val recent = f.expense("Recent shop", day = 300, lines = listOf("LAIT"), productIds = listOf(milk))
        f.expense("Middle", day = 200, lines = listOf("lait"), productIds = listOf(milk))
        f.product("Unused product")
        val product = ExpenseSearchDocs.load(f.db).single { it.kind == EmbeddingKind.PRODUCT }
        assertEquals("Whole milk", product.text)
        assertEquals(recent, product.openExpenseId)
        assertEquals(300L, product.dateDay)
        assertTrue(old != recent)
    }
}
