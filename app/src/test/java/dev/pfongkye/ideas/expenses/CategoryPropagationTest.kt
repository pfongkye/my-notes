package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.bank.BankDraft
import dev.pfongkye.ideas.expenses.bank.BankImporter
import dev.pfongkye.ideas.expenses.bank.BankRepository
import dev.pfongkye.ideas.expenses.bank.BankTx
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Category propagation to similar expenses, the per merchant memory, and the auto-assignment to new expenses and bank drafts. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CategoryPropagationTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private lateinit var bank: BankRepository
    private var food = 0L
    private var transport = 0L
    private var other = 0L

    @Before
    fun setUp() = runBlocking {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = ExpenseRepository(db.expenseDao()) { "EUR" }
        bank = BankRepository(db.bankDao(), repo, db)
        repo.ensureSeeded()
        val cats = db.expenseDao().categories()
        food = cats.first { it.key == "Food" }.id
        transport = cats.first { it.key == "Transport" }.id
        other = cats.first { it.key == "Other" }.id
    }

    @After
    fun tearDown() = db.close()

    private suspend fun add(title: String, category: Long?, day: Long = 100): Long =
        repo.saveWithId(ExpenseEntity(amountMinor = 500, currency = "EUR", categoryId = category, title = title, dateDay = day, createdAt = 1)).first

    private suspend fun categoryOf(id: Long) = repo.expense(id)!!.categoryId

    @Test
    fun offersTheCategoryToUncategorisedSimilarExpenses() = runBlocking {
        val a = add("Boulangerie Paul", null, 1)
        val b = add("CB BOULANGERIE PAUL 03/04", other, 2)
        add("Pharmacie", null, 3)
        val source = add("Boulangerie Paul", food, 4)

        val p = repo.categoryPropagation(source)!!
        val offer = p.analysis as SimilarExpenses.Analysis.Offer
        assertEquals(setOf(a, b), offer.uncategorised.map { it.id }.toSet())
        // Reading the question changes nothing.
        assertNull(categoryOf(a))
    }

    @Test
    fun noQuestionWithoutSimilarOrForTheDefaultCategory() = runBlocking {
        val alone = add("Garage Martin", food)
        assertNull(repo.categoryPropagation(alone))
        add("Boulangerie Paul", null)
        val asOther = add("Boulangerie Paul", other)
        assertNull(repo.categoryPropagation(asOther))
    }

    @Test
    fun conflictNeverOverwritesAndAppliesTheChosenCategoryToAll() = runBlocking {
        val a = add("Uber", transport, 1)
        val b = add("Uber", transport, 2)
        val c = add("Uber", other, 3)
        val source = add("Uber", food, 4)

        val p = repo.categoryPropagation(source)!!
        val conflict = p.analysis as SimilarExpenses.Analysis.Conflict
        assertEquals(mapOf(transport to 2), conflict.counts)
        assertEquals(transport, categoryOf(a))
        assertEquals(transport, categoryOf(b))
        assertEquals(other, categoryOf(c))

        repo.applyCategory(p.similar.map { it.id } + source, transport, p.merchantKey)
        assertEquals(listOf(transport), listOf(a, b, c, source).map { categoryOf(it) }.distinct())
        assertEquals(transport, db.expenseDao().merchantCategory(p.merchantKey)!!.categoryId)
    }

    @Test
    fun keepAsIsSilencesTheSameConflictButNotAnotherCategory() = runBlocking {
        add("Uber", transport, 1)
        val source = add("Uber", food, 2)
        val p = repo.categoryPropagation(source)!!
        repo.rememberKeepAsIs(p.merchantKey, p.categoryId)

        assertNull(repo.categoryPropagation(source))
        // A kept row is not a remembered category.
        assertNull(repo.rememberedCategory("Uber 5/6"))
        // Another conflict (a different chosen category) asks again.
        val other2 = add("Uber", db.expenseDao().categories().first { it.key == "Health" }.id, 3)
        assertTrue(repo.categoryPropagation(other2)!!.analysis is SimilarExpenses.Analysis.Conflict)
    }

    @Test
    fun keepAsIsDoesNotEraseAnExistingRememberedCategory() = runBlocking {
        val key = SimilarExpenses.merchantKey("Carrefour")
        repo.applyCategory(emptyList(), food, key)
        repo.rememberKeepAsIs(key, transport)

        val row = db.expenseDao().merchantCategory(key)!!
        assertEquals(food, row.categoryId)
        assertEquals(false, row.kept)
        assertEquals(food, categoryOf(add("Carrefour", null)))
    }

    @Test
    fun draftSuggestionFollowsALaterApply() = runBlocking {
        val key = SimilarExpenses.merchantKey("Navigo")
        BankImporter(db.bankDao()) { 1 }.import("acc", listOf(BankTx("K1", 8600, "EUR", 20000, "CB NAVIGO 12/03", true, "NAVIGO")))
        val draft = BankDraft.of(db.bankDao().drafts().single())
        assertNull(bank.suggestedCategory(draft))

        repo.applyCategory(emptyList(), transport, key)

        assertEquals(transport, bank.suggestedCategory(draft))
    }

    @Test
    fun rememberedCategoryGoesToNewExpensesWithoutOne() = runBlocking {
        repo.applyCategory(emptyList(), transport, SimilarExpenses.merchantKey("Navigo"))
        val id = add("CB NAVIGO 12/03", null)
        assertEquals(transport, categoryOf(id))
    }

    @Test
    fun explicitChoiceIsNeverOverridden() = runBlocking {
        repo.applyCategory(emptyList(), transport, SimilarExpenses.merchantKey("Navigo"))
        assertEquals(food, categoryOf(add("Navigo", food)))
        assertEquals(other, categoryOf(add("Navigo", other)))
    }

    @Test
    fun agreementOfSimilarExpensesIsUsedWhenNothingIsRemembered() = runBlocking {
        add("Cinema Gaumont", food, 1)
        add("Cinema Gaumont", food, 2)
        assertEquals(food, categoryOf(add("Cinema Gaumont", null, 3)))
    }

    @Test
    fun disagreementGivesNoCategory() = runBlocking {
        add("Cinema Gaumont", food, 1)
        add("Cinema Gaumont", transport, 2)
        assertNull(categoryOf(add("Cinema Gaumont", null, 3)))
    }

    @Test
    fun memoryBeatsAgreement() = runBlocking {
        add("Cinema Gaumont", food, 1)
        repo.applyCategory(emptyList(), transport, SimilarExpenses.merchantKey("Cinema Gaumont"))
        assertEquals(transport, categoryOf(add("Cinema Gaumont", null, 3)))
    }

    @Test
    fun archivedRememberedCategoryIsIgnored() = runBlocking {
        val key = SimilarExpenses.merchantKey("Navigo")
        repo.applyCategory(emptyList(), transport, key)
        repo.removeCategory(transport)
        assertNull(categoryOf(add("Navigo", null)))
    }

    @Test
    fun bankDraftGetsTheRememberedCategoryAsSuggestionAndOnConfirm() = runBlocking {
        repo.applyCategory(emptyList(), transport, SimilarExpenses.merchantKey("Navigo"))
        BankImporter(db.bankDao()) { 1 }.import("acc", listOf(BankTx("K1", 8600, "EUR", 20000, "CB NAVIGO 12/03", true, "NAVIGO")))
        val row = db.bankDao().drafts().single()
        val draft = BankDraft.of(row)
        assertEquals(transport, bank.suggestedCategory(draft))

        bank.confirm(draft.id, bank.prefill(draft))
        val expenseId = bank.expenseIdOf(draft.id)!!
        assertEquals(transport, categoryOf(expenseId))
    }

    @Test
    fun confirmAllAppliesTheRememberedCategory() = runBlocking {
        repo.applyCategory(emptyList(), transport, SimilarExpenses.merchantKey("Navigo"))
        BankImporter(db.bankDao()) { 1 }.import("acc", listOf(BankTx("K1", 8600, "EUR", 20000, "CB NAVIGO 12/03", true, "NAVIGO")))
        val result = bank.confirmAll(db.bankDao().drafts().map { it.id })
        assertEquals(transport, categoryOf(result.confirmed.single().second))
    }

    @Test
    fun deleteAllClearsTheMemory() = runBlocking {
        val key = SimilarExpenses.merchantKey("Navigo")
        repo.applyCategory(emptyList(), transport, key)
        repo.deleteAll()
        assertNull(db.expenseDao().merchantCategory(key))
    }
}
