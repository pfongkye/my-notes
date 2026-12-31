package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.data.PurchasedItemEntity
import dev.pfongkye.ideas.expenses.ExpenseGrouping
import dev.pfongkye.ideas.expenses.MonthRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w360dp-h2400dp-xxhdpi")
class ExpensesGroupedListTest {
    @get:Rule
    val compose = createComposeRule()

    private val day6 = LocalDate.of(2025, 3, 6).toEpochDay()
    private val day5 = LocalDate.of(2025, 3, 5).toEpochDay()
    private val alpha = ExpenseCategoryEntity(1, "Alpha", "other", 0xFF2196F3.toInt(), 0, false)
    private val beta = ExpenseCategoryEntity(2, "Beta", "other", 0xFFE91E63.toInt(), 1, false)
    private val expenses = listOf(
        ExpenseEntity(2, 1_000, "EUR", 2, "Bean", dateDay = day6, createdAt = 2),
        ExpenseEntity(1, 500, "EUR", 1, "Apple", dateDay = day6, createdAt = 1),
        ExpenseEntity(3, 300, "EUR", 1, "Cherry", dateDay = day5, createdAt = 3),
    )
    private fun state(items: List<PurchasedItemEntity> = emptyList(), grouping: ExpenseGrouping = ExpenseGrouping.DATE) = ExpensesState(
        month = MonthRange(YearMonth.of(2025, 3)), categories = listOf(alpha, beta), expenses = expenses, total = 1_800, items = items, grouping = grouping,
    )

    // The overview above the list also names categories and top items, so only what can be tapped is looked at.
    private fun n(text: String, substring: Boolean = false) = compose.onNode(hasText(text, substring = substring) and hasClickAction())

    private fun top(text: String) = n(text).getBoundsInRoot().top

    @Test
    fun byDateIsTheDefaultAndShowsTheRowsOfEveryDay() {
        compose.setContent { IdeasTheme { ExpensesHome(state()) } }
        n("By date").assertIsSelected()
        n("Thursday 6 March").assertIsDisplayed()
        n("Wednesday 5 March").assertIsDisplayed()
        n("Apple").assertIsDisplayed()
        n("Cherry").assertIsDisplayed()
    }

    @Test
    fun tappingADayHeaderHidesItsRowsAndKeepsTheOthers() {
        compose.setContent { IdeasTheme { ExpensesHome(state()) } }
        n("Thursday 6 March").performClick()
        n("Apple").assertDoesNotExist()
        n("Bean").assertDoesNotExist()
        n("Cherry").assertIsDisplayed()
        n("Thursday 6 March").assertIsDisplayed()
        n("Thursday 6 March").performClick()
        n("Apple").assertIsDisplayed()
        n("Bean").assertIsDisplayed()
    }

    @Test
    fun byCategoryShowsTheBiggestCategoryFirstWithItsCountAndTheDateOfEachRow() {
        var chosen: ExpenseGrouping? = null
        compose.setContent { IdeasTheme { ExpensesHome(state(), onGroupingChange = { chosen = it }) } }
        n("By category").performClick()
        assertEquals(ExpenseGrouping.CATEGORY, chosen)
        n("By category").assertIsSelected()
        // Beta (10.00) is above Alpha (8.00), and Alpha has two expenses.
        assertTrue(top("Beta") < top("Alpha"))
        n("2 expenses").assertIsDisplayed()
        n("1 expense").assertIsDisplayed()
        n("5 Mar").assertIsDisplayed()
        n("Wednesday 5 March").assertDoesNotExist()
    }

    @Test
    fun aFoldedCategoryHidesItsRowsOnly() {
        compose.setContent { IdeasTheme { ExpensesHome(state(grouping = ExpenseGrouping.CATEGORY)) } }
        n("Alpha").performClick()
        n("Apple").assertDoesNotExist()
        n("Cherry").assertDoesNotExist()
        n("Bean").assertIsDisplayed()
    }

    @Test
    fun foldedSectionsSurviveARecreation() {
        val tester = StateRestorationTester(compose)
        tester.setContent { IdeasTheme { ExpensesHome(state()) } }
        n("Thursday 6 March").performClick()
        tester.emulateSavedInstanceStateRestore()
        n("Apple").assertDoesNotExist()
        n("Cherry").assertIsDisplayed()
    }

    @Test
    fun theBoughtBeforeChipsAreNotOnTheHomeScreenButInTheAddSheet() {
        val milk = PurchasedItemEntity("milk", "Milk", 150, 1, 3, 1)
        val bought = mutableListOf<PurchasedItemEntity>()
        compose.setContent { IdeasTheme { ExpensesHome(state(items = listOf(milk)), onBuyAgain = { bought += it }) } }
        compose.onNodeWithText("Bought before").assertDoesNotExist()
        assertEquals(0, compose.onAllNodesWithText("Milk", substring = true).fetchSemanticsNodes().size)
        n("Add").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Bought before").assertIsDisplayed()
        n("Milk", substring = true).performClick()
        assertEquals(listOf(milk), bought)
        // The sheet closes once the item is added.
        compose.waitForIdle()
        compose.onNodeWithText("Bought before").assertDoesNotExist()
    }

    @Test
    fun theSheetOfANewExpenseWithoutItemsHasNoBoughtBeforeRow() {
        compose.setContent { IdeasTheme { ExpensesHome(state()) } }
        n("Add").performClick()
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("Bought before").fetchSemanticsNodes().size)
    }
}
