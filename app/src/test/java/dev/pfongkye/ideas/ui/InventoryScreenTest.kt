package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.data.ProductEntity
import dev.pfongkye.ideas.data.ProductMonthRow
import dev.pfongkye.ideas.expenses.InventoryState
import dev.pfongkye.ideas.expenses.MonthRange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.YearMonth

/** The products screen: the empty month, a month with products and the forecast section. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class InventoryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val march = MonthRange(YearMonth.of(2025, 3))
    private val kiwi = ProductEntity(1, "Kiwi", "kiwi", null, null, 0)
    private val calls = mutableListOf<String>()

    private fun show(state: InventoryState) = compose.setContent {
        IdeasTheme {
            InventoryScreen(
                state = state,
                onPreviousMonth = { calls += "previous" },
                onNextMonth = { calls += "next" },
                onRename = { id, name -> calls += "rename:$id:$name" },
                onMerge = { a, b -> calls += "merge:$a:$b" },
                onSetCategory = { id, c -> calls += "category:$id:$c" },
                onSetBarcode = { id, b -> calls += "barcode:$id:$b" },
                onBack = { calls += "back" },
            )
        }
    }

    private fun stateWith(rows: List<ProductMonthRow>) =
        InventoryState.build(march, "EUR", emptyList(), listOf(kiwi), rows, emptyList(), emptyList(), emptyMap(), emptyList())

    @Test
    fun emptyMonthShowsTheEmptyStateAndNoForecastNumbers() {
        show(stateWith(emptyList()))
        compose.onNodeWithText("No products this month. Products appear once a receipt with its lines is saved.").assertIsDisplayed()
        compose.onNodeWithText("Not enough history yet. Forecasts appear once products were bought in an earlier month.").assertIsDisplayed()
    }

    @Test
    fun monthButtonsAndBackReport() {
        show(stateWith(emptyList()))
        compose.onNodeWithText("‹ Previous").performClick()
        compose.onNodeWithText("Next ›").performClick()
        compose.onNodeWithText("Back").performClick()
        assertEquals(listOf("previous", "next", "back"), calls)
    }

    @Test
    fun listsTheProductsOfTheMonthWithTheForecast() {
        show(stateWith(listOf(ProductMonthRow(1, "2025-02", "", null, 2000, 1, 400, 0), ProductMonthRow(1, "2025-03", "", null, 3000, 2, 900, 60))))
        compose.onAllNodesWithText("Kiwi").assertCountEquals(3)
        compose.onNodeWithText("×3 · Purchases: 2 · No category").assertExists()
        compose.onNodeWithText("Forecast for April 2025").assertIsDisplayed()
    }
}
