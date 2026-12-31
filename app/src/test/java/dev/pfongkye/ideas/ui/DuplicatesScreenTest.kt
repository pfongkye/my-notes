package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.sync.DuplicatePair
import dev.pfongkye.ideas.sync.WireExpense
import dev.pfongkye.ideas.sync.WireLine
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class DuplicatesScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = DuplicatesActions(
        onBack = { calls += "back" },
        onKeepBoth = { calls += "keep:$it" },
        onMerge = { calls += "merge:$it" },
    )

    private val local = ExpenseEntity(id = 1, amountMinor = 1250, currency = "EUR", categoryId = null, title = "Carrefour Market", dateDay = 20000, createdAt = 1)
    private fun incoming(syncId: String = "s1", lines: Int = 2) = WireExpense(
        syncId = syncId, hlc = "h", amountMinor = 1250, currency = "EUR", dateDay = 20001, title = "Carrefour Market Lyon",
        lines = List(lines) { WireLine(position = it, name = "Item $it", quantityMilli = 1000, unitPriceMinor = 100, totalMinor = 100) },
    )

    private fun show(pairs: List<DuplicatePair>) = compose.setContent { IdeasTheme { DuplicatesScreen(pairs, actions) } }

    @Test
    fun emptyStateSaysThereAreNoDuplicates() {
        show(emptyList())
        compose.onNodeWithText("No possible duplicates.").assertIsDisplayed()
    }

    @Test
    fun showsBothExpensesSideBySideWithTheirLines() {
        show(listOf(DuplicatePair("s1", incoming(), local, localLineCount = 0, receivedAt = 1)))
        compose.onNodeWithText("On this phone").assertIsDisplayed()
        compose.onNodeWithText("From the household").assertIsDisplayed()
        compose.onNodeWithText("Carrefour Market").assertIsDisplayed()
        compose.onNodeWithText("Carrefour Market Lyon").assertIsDisplayed()
        compose.onNodeWithText("2 product lines").assertIsDisplayed()
    }

    @Test
    fun mergeAndKeepBothReportTheHeldSyncId() {
        show(listOf(DuplicatePair("s1", incoming(), local, 0, 1), DuplicatePair("s2", incoming("s2"), local, 0, 2)))
        compose.onAllNodesWithText("Merge").onFirst().performScrollTo().performClick()
        compose.onAllNodesWithText("Keep both").onFirst().performScrollTo().performClick()
        assertEquals(listOf("merge:s1", "keep:s1"), calls)
    }

    @Test
    fun aLocalExpenseThatWasDeletedOffersOnlyToKeepTheIncomingOne() {
        show(listOf(DuplicatePair("s1", incoming(), null, 0, 1)))
        compose.onNodeWithText("Deleted on this phone").assertIsDisplayed()
        compose.onNodeWithText("Keep both").assertIsDisplayed()
        compose.onAllNodesWithText("Merge").assertCountEquals(0)
    }

    @Test
    fun backCallsBack() {
        show(emptyList())
        compose.onNodeWithText("Back").performClick()
        assertEquals(listOf("back"), calls)
    }
}

