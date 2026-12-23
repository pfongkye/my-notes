package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.CategoryTotal
import dev.pfongkye.ideas.data.DayTotal
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.expenses.ExpenseCategories
import dev.pfongkye.ideas.expenses.MonthRange
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.YearMonth

/** Renders the expenses overview charts into docs/pr-screenshots/expenses, in English and French. Skipped unless Gradle is run with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExpensesScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val month = MonthRange(YearMonth.of(2025, 3))
    private fun day(d: Int, m: Int = 3) = LocalDate.of(if (m > 3) 2024 else 2025, m, d).toEpochDay()

    private val categories = ExpenseCategories.defaults.mapIndexed { i, c ->
        ExpenseCategoryEntity(i + 1L, c.name, c.iconKey, c.color, i, true)
    }

    private fun expense(id: Long, title: String, amount: Long, category: Long, d: Int) =
        ExpenseEntity(id, amount, "EUR", category, title, dateDay = day(d), createdAt = id)

    private val expenses = listOf(
        expense(1, "Rent", 52_000, 5, 1), expense(2, "Groceries Lidl", 14_820, 2, 6), expense(3, "Lunch", 1_240, 1, 8),
        expense(4, "Water", 150, 3, 9), expense(5, "Water", 150, 3, 15), expense(6, "Train", 4_500, 4, 18),
        expense(7, "Cinema", 2_400, 7, 22), expense(8, "Pharmacy", 1_890, 6, 25),
    )
    private val total = expenses.sumOf { it.amountMinor }
    private val trend = listOf(
        DayTotal(day(10, 10), 61_000), DayTotal(day(10, 11), 74_000), DayTotal(day(10, 12), 98_000),
        DayTotal(day(10, 1), 69_000), DayTotal(day(10, 2), 71_500),
    ) + expenses.groupBy { it.dateDay }.map { (d, l) -> DayTotal(d, l.sumOf { it.amountMinor }) }.sortedBy { it.day }

    private fun state(limit: Long?) = ExpensesState(
        month = month, categories = categories, expenses = expenses, total = total,
        byCategory = expenses.groupBy { it.categoryId }.map { (c, l) -> CategoryTotal(c, l.sumOf { it.amountMinor }) },
        byDay = trend.filter { it.day in month }, trend = trend,
        budgets = listOfNotNull(limit?.let { BudgetEntity(1, null, null, it) }),
        overall = limit?.let { BudgetStatus(it, total) },
    )

    private fun shoot(name: String, state: ExpensesState) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h1000dp")
            compose.setContent { IdeasTheme { Box(Modifier.size(360.dp, 1000.dp).padding(8.dp)) { Content(state) } } }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    @Composable
    private fun Content(state: ExpensesState) = ExpensesOverview(state)

    @Test
    fun overviewWithBudgetWarning() = shoot("overview-warning", state(limit = 100_000))

    @Test
    fun overviewOverBudget() = shoot("overview-over", state(limit = 70_000))

    @Test
    fun overviewNoBudget() = shoot("overview-no-budget", state(limit = null))

    @Test
    fun overviewEmpty() = shoot("overview-empty", ExpensesState(month = month))
}
