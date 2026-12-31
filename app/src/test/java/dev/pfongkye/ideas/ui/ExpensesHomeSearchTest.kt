package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.expenses.MonthRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h800dp-xxhdpi")
class ExpensesHomeSearchTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theSearchIconOpensTheSearch() {
        var opened = 0
        compose.setContent { IdeasTheme { ExpensesHome(ExpensesState(month = MonthRange(YearMonth.of(2025, 3))), onOpenSearch = { opened++ }) } }
        compose.onNodeWithContentDescription("Search expenses").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun aSearchResultOpensTheEditSheetOnceItsExpenseIsShown() {
        val day = LocalDate.of(2025, 3, 6).toEpochDay()
        val expense = ExpenseEntity(5, 1_482, "EUR", 1, "Zebra snacks", dateDay = day, createdAt = 1)
        val category = ExpenseCategoryEntity(1, "other", "other", 0, 0, true)
        var handled = 0
        compose.setContent {
            IdeasTheme {
                ExpensesHome(
                    ExpensesState(month = MonthRange(YearMonth.of(2025, 3)), categories = listOf(category), expenses = listOf(expense)),
                    openExpenseRequest = 5, onExpenseRequestHandled = { handled++ },
                )
            }
        }
        compose.waitForIdle()
        assertEquals(1, handled)
    }
}
