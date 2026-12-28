package dev.pfongkye.ideas.expenses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseRepositoryTest {
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private val march = MonthRange.of(LocalDate.of(2025, 3, 1))
    private val day = LocalDate.of(2025, 3, 12).toEpochDay()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        repo = ExpenseRepository(db.expenseDao()) { "EUR" }
    }

    @After
    fun tearDown() = db.close()

    private fun expense(amount: Long, category: Long?, title: String = "Water", quantity: Int = 1, date: Long = day) =
        ExpenseEntity(amountMinor = amount, currency = "EUR", categoryId = category, title = title, dateDay = date, quantity = quantity, createdAt = 1)

    @Test
    fun seedsTheDefaultCategoriesOnce() = runBlocking {
        repo.ensureSeeded()
        repo.ensureSeeded()
        val names = db.expenseDao().categories().map { it.name }
        assertEquals(listOf("Food", "Groceries", "Transport", "Housing", "Health", "Leisure", "Other"), names)
    }

    @Test
    fun totalsByCategoryAndDayForTheMonth() = runBlocking {
        repo.ensureSeeded()
        val dao = db.expenseDao()
        val groceries = dao.categories().first { it.name == "Groceries" }.id
        val food = dao.categories().first { it.name == "Food" }.id
        repo.save(expense(150, groceries))
        repo.save(expense(250, groceries, date = day + 1))
        repo.save(expense(1200, food, "Lunch"))
        repo.save(expense(999, food, "April", date = LocalDate.of(2025, 4, 2).toEpochDay()))
        val byCategory = dao.observeTotalsByCategory(march.startDay, march.endDay).first().associate { it.categoryId to it.total }
        assertEquals(mapOf(groceries to 400L, food to 1200L), byCategory)
        assertEquals(listOf(day to 1350L, day + 1 to 250L), dao.observeTotalsByDay(march.startDay, march.endDay).first().map { it.day to it.total })
        assertEquals(3, dao.observeRange(march.startDay, march.endDay).first().size)
    }

    @Test
    fun remembersItemsBoughtBefore() = runBlocking {
        repo.ensureSeeded()
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }.id
        repo.save(expense(360, groceries, "Water", quantity = 3))
        repo.save(expense(100, groceries, "water"))
        val item = db.expenseDao().purchasedItems().single()
        assertEquals("water", item.key)
        assertEquals(2, item.timesBought)
        assertEquals(100, item.lastUnitPrice)
        assertEquals(groceries, item.categoryId)
        assertEquals(listOf(HistoryItem("water", groceries)), repo.history())
    }

    @Test
    fun budgetAlertsFireOncePerLevelPerMonth() = runBlocking {
        repo.ensureSeeded()
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }.id
        repo.setBudget(null, 10000, 80)
        repo.setBudget(groceries, 1000, 50)

        // 4.00 of 10.00 in the category: nothing yet.
        assertTrue(repo.save(expense(400, groceries)).isEmpty())
        // 5.00 reaches the 50% warning of the category budget.
        val warn = repo.save(expense(100, groceries))
        assertEquals(listOf(BudgetLevel.WARNING), warn.map { it.level })
        assertEquals(groceries, warn.single().budget.categoryId)
        // Still in the warning band: no repeat.
        assertTrue(repo.save(expense(100, groceries)).isEmpty())
        // Reaching the limit alerts once more.
        val over = repo.save(expense(500, groceries))
        assertEquals(listOf(BudgetLevel.OVER), over.map { it.level })
        assertTrue(repo.save(expense(50, groceries)).isEmpty())
        // The overall budget (100.00) got its own warning when the total reached 80.00.
        val overall = repo.save(expense(7000, null, "Rent"))
        assertEquals(listOf(null), overall.map { it.budget.categoryId })
        assertEquals(BudgetLevel.WARNING, overall.single().level)
        // Another month starts clean.
        val april = LocalDate.of(2025, 4, 3).toEpochDay()
        assertEquals(listOf(BudgetLevel.OVER), repo.save(expense(1000, groceries, date = april)).map { it.level })
    }

    @Test
    fun editingCanCrossAThresholdAndDeletingDoesNotAlert() = runBlocking {
        repo.ensureSeeded()
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }.id
        repo.setBudget(groceries, 1000, 80)
        repo.save(expense(300, groceries))
        val id = db.expenseDao().observeRange(march.startDay, march.endDay).first().single().id
        val edited = db.expenseDao().expense(id)!!.copy(amountMinor = 1200)
        assertEquals(listOf(BudgetLevel.OVER), repo.save(edited).map { it.level })
        repo.delete(edited)
        assertEquals(0, db.expenseDao().expenseCount())
        repo.restore(edited)
        assertEquals(1, db.expenseDao().expenseCount())
        // The edit did not create a second row nor a second item bought before.
        assertEquals(1, db.expenseDao().purchasedItems().single().timesBought)
    }

    @Test
    fun budgetCanBeChangedAndRemoved() = runBlocking {
        repo.setBudget(null, 5000, 70)
        repo.setBudget(null, 6000, 90)
        val budget = db.expenseDao().budgets().single()
        assertEquals(6000, budget.limitMinor)
        assertEquals(90, budget.warnPercent)
        repo.setBudget(null, null, 90)
        assertTrue(db.expenseDao().budgets().isEmpty())
    }

    @Test
    fun deleteAllClearsEverythingAndReseedsCategories() = runBlocking {
        repo.ensureSeeded()
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }.id
        repo.setBudget(groceries, 1000, 80)
        repo.save(expense(100, groceries))
        repo.deleteAll()
        val dao = db.expenseDao()
        assertEquals(0, dao.expenseCount())
        assertTrue(dao.budgets().isEmpty())
        assertTrue(dao.purchasedItems().isEmpty())
        assertEquals(7, dao.categoryCount())
    }

    @Test
    fun concurrentSavesAlertOnceForTheSameBudget() = runBlocking {
        repo.ensureSeeded()
        repo.setBudget(null, 1000, 80)
        val results = (1..8).map { async(Dispatchers.Default) { repo.save(expense(200, null, "Item $it")) } }.awaitAll()
        // Total 1600 of 1000: the warning and the over-limit level each fire exactly once.
        val levels = results.flatten().map { it.level }
        assertEquals(2, levels.size)
        assertEquals(setOf(BudgetLevel.WARNING, BudgetLevel.OVER), levels.toSet())
    }

    private suspend fun seededWithBudget(): Long {
        repo.ensureSeeded()
        val id = db.expenseDao().categories().first { it.name == "Groceries" }.id
        repo.setBudget(id, 1000, 80)
        return id
    }

    @Test
    fun addsACategoryAtTheEndWithAColour() = runBlocking {
        repo.ensureSeeded()
        assertEquals(CategoryResult.OK, repo.addCategory("  Pets "))
        val all = db.expenseDao().activeCategories()
        assertEquals("Pets", all.last().name)
        assertEquals(false, all.last().builtin)
        assertEquals(null, all.last().key)
        assertEquals(8, all.size)
    }

    @Test
    fun refusesEmptyAndDuplicateNames() = runBlocking {
        repo.ensureSeeded()
        assertEquals(CategoryResult.EMPTY, repo.addCategory("   "))
        assertEquals(CategoryResult.DUPLICATE, repo.addCategory("food"))
        repo.addCategory("Café")
        assertEquals(CategoryResult.DUPLICATE, repo.addCategory("CAFE"))
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }.id
        assertEquals(CategoryResult.DUPLICATE, repo.renameCategory(groceries, "Food"))
        assertEquals(CategoryResult.EMPTY, repo.renameCategory(groceries, " "))
        assertEquals(CategoryResult.NOT_FOUND, repo.renameCategory(999, "X"))
    }

    @Test
    fun renamingADefaultKeepsItsKeyButShowsTheTypedName() = runBlocking {
        repo.ensureSeeded()
        val groceries = db.expenseDao().categories().first { it.name == "Groceries" }
        assertEquals(CategoryResult.OK, repo.renameCategory(groceries.id, "Supermarché"))
        val renamed = db.expenseDao().categories().first { it.id == groceries.id }
        assertEquals("Supermarché", renamed.name)
        assertEquals("Groceries", renamed.key)
        assertEquals(false, renamed.builtin)
        assertEquals(listOf(ParserCategory(groceries.id, "Groceries", "Supermarché")), repo.parserCategories().filter { it.id == groceries.id })
    }

    @Test
    fun removingArchivesKeepsTheExpenseAndDropsTheBudget() = runBlocking {
        val groceries = seededWithBudget()
        repo.save(expense(500, groceries))
        assertEquals(CategoryResult.OK, repo.removeCategory(groceries))
        val dao = db.expenseDao()
        assertTrue(dao.activeCategories().none { it.id == groceries })
        val kept = dao.categories().first { it.id == groceries }
        assertEquals(true, kept.archived)
        assertEquals("Groceries", kept.name)
        assertEquals(groceries, dao.observeRange(march.startDay, march.endDay).first().single().categoryId)
        assertTrue(dao.budgets().isEmpty())
        assertTrue(repo.parserCategories().none { it.id == groceries })
    }

    @Test
    fun historyForgetsArchivedCategories() = runBlocking {
        repo.ensureSeeded()
        val food = db.expenseDao().categories().first { it.name == "Food" }.id
        repo.save(expense(500, food, "Pizza"))
        repo.removeCategory(food)
        assertEquals(listOf(HistoryItem("Pizza", null)), repo.history())
    }

    @Test
    fun theLastActiveCategoryCannotBeRemoved() = runBlocking {
        repo.ensureSeeded()
        val all = db.expenseDao().activeCategories()
        all.dropLast(1).forEach { assertEquals(CategoryResult.OK, repo.removeCategory(it.id)) }
        assertEquals(CategoryResult.LAST_ACTIVE, repo.removeCategory(all.last().id))
        assertEquals(1, db.expenseDao().activeCategories().size)
    }

    @Test
    fun concurrentRemovesNeverArchiveTheLastActiveCategory() = runBlocking {
        repo.ensureSeeded()
        val all = db.expenseDao().activeCategories()
        val results = all.map { c -> async(Dispatchers.Default) { repo.removeCategory(c.id) } }.awaitAll()
        assertEquals(1, db.expenseDao().activeCategories().size)
        assertEquals(1, results.count { it == CategoryResult.LAST_ACTIVE })
    }

    @Test
    fun concurrentAddsOfTheSameNameCreateOneCategory() = runBlocking {
        repo.ensureSeeded()
        val results = (1..4).map { async(Dispatchers.Default) { repo.addCategory("Pets") } }.awaitAll()
        assertEquals(1, results.count { it == CategoryResult.OK })
        assertEquals(1, db.expenseDao().activeCategories().count { it.name == "Pets" })
    }

    @Test
    fun addingARemovedNameBringsTheCategoryBack() = runBlocking {
        repo.ensureSeeded()
        val food = db.expenseDao().categories().first { it.name == "Food" }
        repo.removeCategory(food.id)
        assertEquals(CategoryResult.OK, repo.addCategory("food"))
        val back = db.expenseDao().categories().first { it.id == food.id }
        assertEquals(false, back.archived)
        assertEquals("food", back.name)
        assertEquals(7, db.expenseDao().categories().size)
    }

    @Test
    fun deleteAllSeedsTheDefaultsWithoutWater() = runBlocking {
        repo.ensureSeeded()
        repo.addCategory("Pets")
        repo.deleteAll()
        assertEquals(listOf("Food", "Groceries", "Transport", "Housing", "Health", "Leisure", "Other"), db.expenseDao().categories().map { it.name })
    }

    private val mascarpone = ReceiptLine(
        "GALBANI MASCARPONE", ReceiptQuantity.count(2), 257, 514, listOf(ReceiptDiscount(155, 60)),
    )
    private val lime = ReceiptLine("LIME VRAC", ReceiptQuantity.weight(80, "kg"), 499, 40)

    @Test
    fun saveStoresTheLinesWithTheExpense_andLoadsThemInOrder() = runBlocking {
        repo.save(expense(1000, null, "Shop"), listOf(mascarpone, lime))
        val id = db.expenseDao().observeRange(day, day).first().single().id
        assertEquals(listOf(mascarpone, lime), repo.linesOf(id))
    }

    @Test
    fun editingWithoutLines_keepsThem_andWithAListReplacesThem() = runBlocking {
        repo.save(expense(1000, null, "Shop"), listOf(mascarpone, lime))
        val saved = db.expenseDao().observeRange(day, day).first().single()
        repo.save(saved.copy(title = "Renamed"))
        assertEquals(listOf(mascarpone, lime), repo.linesOf(saved.id))
        repo.save(saved, listOf(lime))
        assertEquals(listOf(lime), repo.linesOf(saved.id))
        repo.save(saved, emptyList())
        assertTrue(repo.linesOf(saved.id).isEmpty())
    }

    @Test
    fun deletingTheExpenseRemovesItsLines_andRestoreBringsThemBack() = runBlocking {
        repo.save(expense(1000, null, "Shop"), listOf(mascarpone, lime))
        val saved = db.expenseDao().observeRange(day, day).first().single()
        val removed = repo.delete(saved)
        assertEquals(listOf(mascarpone, lime), removed)
        assertTrue(db.expenseDao().receiptLines(saved.id).isEmpty())
        repo.restore(saved, removed)
        assertEquals(listOf(mascarpone, lime), repo.linesOf(saved.id))
    }

    @Test
    fun deleteAllRemovesTheLines() = runBlocking {
        repo.save(expense(1000, null, "Shop"), listOf(lime))
        repo.deleteAll()
        assertTrue(db.query("SELECT COUNT(*) FROM receipt_line", null).use { it.moveToFirst() && it.getInt(0) == 0 })
    }

    @Test
    fun rereadLines_replaceTheOldOnesWithoutDuplicates() = runBlocking {
        repo.save(expense(1000, null, "Shop"), listOf(mascarpone))
        val saved = db.expenseDao().observeRange(day, day).first().single()
        repo.save(saved, listOf(lime))
        assertEquals(listOf(lime), repo.linesOf(saved.id))
        assertTrue(db.query("SELECT COUNT(*) FROM receipt_line", null).use { it.moveToFirst() && it.getInt(0) == 1 })
    }
}
