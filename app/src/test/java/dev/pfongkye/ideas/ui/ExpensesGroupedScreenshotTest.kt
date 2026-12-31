package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.data.BudgetEntity
import dev.pfongkye.ideas.data.CategoryTotal
import dev.pfongkye.ideas.data.DayTotal
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.PurchasedItemEntity
import dev.pfongkye.ideas.expenses.BudgetStatus
import dev.pfongkye.ideas.expenses.ExpenseCategories
import dev.pfongkye.ideas.expenses.ExpenseGrouping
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

/**
 * Renders the grouped expense list into docs/pr-screenshots/expenses-grouped-list, in English and French. Skipped unless
 * Gradle is run with -Pscreenshots. The add sheet is a dialog window that onRoot cannot capture, so its Bought before row is
 * drawn on its own in a column with the sheet title.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExpensesGroupedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val month = MonthRange(YearMonth.of(2025, 3))
    private fun day(d: Int) = LocalDate.of(2025, 3, d).toEpochDay()

    private val categories = ExpenseCategories.defaults.mapIndexed { i, c ->
        ExpenseCategoryEntity(i + 1L, c.name, c.iconKey, c.color, i, true, key = c.name)
    }

    private fun id(name: String) = categories.first { it.name == name }.id

    private fun expense(id: Long, title: String, amount: Long, category: Long?, d: Int) =
        ExpenseEntity(id, amount, "EUR", category, title, dateDay = day(d), createdAt = id)

    // Newest day first, as the query returns them.
    private val expenses = listOf(
        expense(8, "Pharmacy", 1_890, id("Health"), 25),
        expense(7, "Cinema", 2_400, id("Leisure"), 22),
        expense(6, "Train", 4_500, id("Transport"), 18),
        expense(5, "Bread", 150, id("Groceries"), 15),
        expense(4, "Lunch", 1_240, id("Food"), 8),
        expense(3, "Gift", 3_000, null, 8),
        expense(2, "Groceries Lidl", 14_820, id("Groceries"), 6),
        expense(1, "Rent", 52_000, id("Housing"), 1),
    )
    private val total = expenses.sumOf { it.amountMinor }

    private fun state(grouping: ExpenseGrouping) = ExpensesState(
        month = month, categories = categories, expenses = expenses, total = total,
        byCategory = expenses.groupBy { it.categoryId }.map { (c, l) -> CategoryTotal(c, l.sumOf { it.amountMinor }) },
        byDay = expenses.groupBy { it.dateDay }.map { (d, l) -> DayTotal(d, l.sumOf { it.amountMinor }) }.sortedBy { it.day },
        trend = expenses.groupBy { it.dateDay }.map { (d, l) -> DayTotal(d, l.sumOf { it.amountMinor }) }.sortedBy { it.day },
        budgets = listOf(BudgetEntity(1, null, null, 90_000)),
        overall = BudgetStatus(90_000, total),
        grouping = grouping,
    )

    private val items = listOf(
        PurchasedItemEntity("milk", "Milk", 150, 2, 12, 3),
        PurchasedItemEntity("bread", "Bread", 150, 2, 9, 2),
        PurchasedItemEntity("coffee", "Coffee beans", 899, 1, 4, 1),
    )

    // One language per test: the folded sections are saved state, which a second setContent in the same test would restore and toggle back.
    private fun shoot(name: String, lang: String, grouping: ExpenseGrouping, fold: String? = null) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-w360dp-h2500dp")
        compose.setContent { IdeasTheme { Box(Modifier.size(360.dp, 2500.dp)) { ExpensesHome(state(grouping)) } } }
        fold?.let { compose.onNode(hasText(it) and hasClickAction()).performClick() }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
    }

    @Test fun byDateExpandedEn() = shoot("by-date-expanded", "en", ExpenseGrouping.DATE)
    @Test fun byDateExpandedFr() = shoot("by-date-expanded", "fr", ExpenseGrouping.DATE)
    @Test fun byDateCollapsedEn() = shoot("by-date-collapsed", "en", ExpenseGrouping.DATE, "Saturday 8 March")
    @Test fun byDateCollapsedFr() = shoot("by-date-collapsed", "fr", ExpenseGrouping.DATE, "Samedi 8 mars")
    @Test fun byCategoryExpandedEn() = shoot("by-category-expanded", "en", ExpenseGrouping.CATEGORY)
    @Test fun byCategoryExpandedFr() = shoot("by-category-expanded", "fr", ExpenseGrouping.CATEGORY)
    @Test fun byCategoryCollapsedEn() = shoot("by-category-collapsed", "en", ExpenseGrouping.CATEGORY, "Housing")
    @Test fun byCategoryCollapsedFr() = shoot("by-category-collapsed", "fr", ExpenseGrouping.CATEGORY, "Logement")

    @Test
    fun buyAgainInTheAddSheetEn() = shootSheet("en")

    @Test
    fun buyAgainInTheAddSheetFr() = shootSheet("fr")

    private fun shootSheet(lang: String) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-w360dp-h400dp")
        compose.setContent {
            IdeasTheme { Box(Modifier.size(360.dp, 200.dp).padding(horizontal = 16.dp, vertical = 8.dp)) { SheetTop() } }
        }
        compose.onRoot().captureRoboImage(File(out, "buy-again-in-add-sheet-$lang.png").path)
    }

    @Composable
    private fun SheetTop() {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
            androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(dev.pfongkye.ideas.R.string.expense_add), style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
            BoughtBeforeRow(items, "EUR") {}
        }
    }
}
