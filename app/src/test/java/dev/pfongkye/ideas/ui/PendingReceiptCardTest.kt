package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.data.PendingReceiptState
import dev.pfongkye.ideas.expenses.ExpenseDraft
import dev.pfongkye.ideas.expenses.PendingReceipt
import dev.pfongkye.ideas.expenses.ReceiptProblem
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class PendingReceiptCardTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(pending: PendingReceipt, onOpen: () -> Unit = {}, onRetry: () -> Unit = {}, onDiscard: () -> Unit = {}) {
        compose.setContent { PendingReceiptCard(pending, "EUR", null, onOpen, onRetry, onDiscard) }
    }

    @Test
    fun runningShowsTheReadingLineAndOnlyDiscard() {
        show(PendingReceipt("1", "a.jpg", PendingReceiptState.RUNNING))
        compose.onNodeWithText("Reading the receipt…").assertIsDisplayed()
        compose.onNodeWithText("Discard").assertIsDisplayed()
        compose.onNodeWithText("Open").assertDoesNotExist()
    }

    @Test
    fun doneShowsWhatWasFoundAndOpenCallsBack() {
        var opened = 0
        val draft = ExpenseDraft(amountMinor = 1230, title = "Monoprix")
        show(PendingReceipt("1", "a.jpg", PendingReceiptState.DONE, draft = draft), onOpen = { opened++ })
        compose.onNodeWithText("Ready: Monoprix", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun failedShowsTheProblemAndRetryCallsBack() {
        var retried = 0
        show(PendingReceipt("1", "a.jpg", PendingReceiptState.FAILED, problem = ReceiptProblem.NO_MODEL), onRetry = { retried++ })
        compose.onNodeWithText("Could not be read.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        assertEquals(1, retried)
    }

    @Test
    fun discardCallsBack() {
        var discarded = 0
        show(PendingReceipt("1", "a.jpg", PendingReceiptState.FAILED, problem = ReceiptProblem.OTHER), onDiscard = { discarded++ })
        compose.onNodeWithText("Discard").performClick()
        assertEquals(1, discarded)
    }
}
