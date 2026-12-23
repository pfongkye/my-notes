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
        assertEquals(listOf("Food", "Groceries", "Water", "Transport", "Housing", "Health", "Leisure", "Other"), names)
    }

    @Test
    fun totalsByCategoryAndDayForTheMonth() = runBlocking {
        repo.ensureSeeded()
        val dao = db.expenseDao()
        val water = dao.categories().first { it.name == "Water" }.id
        val food = dao.categories().first { it.name == "Food" }.id
        repo.save(expense(150, water))
        repo.save(expense(250, water, date = day + 1))
        repo.save(expense(1200, food, "Lunch"))
        repo.save(expense(999, food, "April", date = LocalDate.of(2025, 4, 2).toEpochDay()))
        val byCategory = dao.observeTotalsByCategory(march.startDay, march.endDay).first().associate { it.categoryId to it.total }
        assertEquals(mapOf(water to 400L, food to 1200L), byCategory)
        assertEquals(listOf(day to 1350L, day + 1 to 250L), dao.observeTotalsByDay(march.startDay, march.endDay).first().map { it.day to it.total })
        assertEquals(3, dao.observeRange(march.startDay, march.endDay).first().size)
    }

    @Test
    fun remembersItemsBoughtBefore() = runBlocking {
        repo.ensureSeeded()
        val water = db.expenseDao().categories().first { it.name == "Water" }.id
        repo.save(expense(360, water, "Water", quantity = 3))
        repo.save(expense(100, water, "water"))
        val item = db.expenseDao().purchasedItems().single()
        assertEquals("water", item.key)
        assertEquals(2, item.timesBought)
        assertEquals(100, item.lastUnitPrice)
        assertEquals(water, item.categoryId)
        assertEquals(listOf(HistoryItem("water", water)), repo.history())
    }

    @Test
    fun budgetAlertsFireOncePerLevelPerMonth() = runBlocking {
        repo.ensureSeeded()
        val water = db.expenseDao().categories().first { it.name == "Water" }.id
        repo.setBudget(null, 10000, 80)
        repo.setBudget(water, 1000, 50)

        // 4.00 of 10.00 in the category: nothing yet.
        assertTrue(repo.save(expense(400, water)).isEmpty())
        // 5.00 reaches the 50% warning of the category budget.
        val warn = repo.save(expense(100, water))
        assertEquals(listOf(BudgetLevel.WARNING), warn.map { it.level })
        assertEquals(water, warn.single().budget.categoryId)
        // Still in the warning band: no repeat.
        assertTrue(repo.save(expense(100, water)).isEmpty())
        // Reaching the limit alerts once more.
        val over = repo.save(expense(500, water))
        assertEquals(listOf(BudgetLevel.OVER), over.map { it.level })
        assertTrue(repo.save(expense(50, water)).isEmpty())
        // The overall budget (100.00) got its own warning when the total reached 80.00.
        val overall = repo.save(expense(7000, null, "Rent"))
        assertEquals(listOf(null), overall.map { it.budget.categoryId })
        assertEquals(BudgetLevel.WARNING, overall.single().level)
        // Another month starts clean.
        val april = LocalDate.of(2025, 4, 3).toEpochDay()
        assertEquals(listOf(BudgetLevel.OVER), repo.save(expense(1000, water, date = april)).map { it.level })
    }

    @Test
    fun editingCanCrossAThresholdAndDeletingDoesNotAlert() = runBlocking {
        repo.ensureSeeded()
        val water = db.expenseDao().categories().first { it.name == "Water" }.id
        repo.setBudget(water, 1000, 80)
        repo.save(expense(300, water))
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
        val water = db.expenseDao().categories().first { it.name == "Water" }.id
        repo.setBudget(water, 1000, 80)
        repo.save(expense(100, water))
        repo.deleteAll()
        val dao = db.expenseDao()
        assertEquals(0, dao.expenseCount())
        assertTrue(dao.budgets().isEmpty())
        assertTrue(dao.purchasedItems().isEmpty())
        assertEquals(8, dao.categoryCount())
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
}
