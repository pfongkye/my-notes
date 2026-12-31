package dev.pfongkye.ideas.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderState
import dev.pfongkye.ideas.expenses.imports.ReceiptFolderStatus
import dev.pfongkye.ideas.expenses.links.ReceiptLinkSuggestion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The actions of the receipt link screens: Link, Not this one, another candidate, Unlink, and the folder settings buttons. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-w411dp-h891dp-xxhdpi")
class ReceiptImportUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val linked = mutableListOf<Pair<String, Long>>()
    private val rejected = mutableListOf<Pair<String, Long>>()

    private fun screen(suggestions: List<ReceiptLinkSuggestion>) = compose.setContent {
        IdeasTheme {
            ReceiptLinksScreen(
                suggestions = suggestions,
                currency = "EUR",
                onLink = { s, tx -> linked += s.receipt.key to tx; true },
                onReject = { s, tx -> rejected += s.receipt.key to tx },
                onBack = {},
            )
        }
    }

    @Test
    fun linkButtonLinksTheBestMovement() {
        screen(listOf(ReceiptImportFixtures.suggestion))
        compose.onNodeWithText("Link").performClick()
        compose.waitForIdle()
        assertEquals(listOf("hash-1" to 1L), linked)
        compose.onNodeWithText("Linked").assertIsDisplayed()
    }

    @Test
    fun notThisOneRejectsTheBestMovement() {
        screen(listOf(ReceiptImportFixtures.suggestion))
        compose.onNodeWithText("Not this one").performClick()
        assertEquals(listOf("hash-1" to 1L), rejected)
        assertTrue(linked.isEmpty())
    }

    @Test
    fun otherCandidatesOpenAndOneCanBeLinked() {
        screen(listOf(ReceiptImportFixtures.suggestion))
        compose.onNodeWithText("Other candidates (2)").performClick()
        compose.onNodeWithText("Hide other candidates").assertIsDisplayed()
        // The second candidate has its own Link button: the third Link-labelled button on the card is the last one.
        val buttons = compose.onAllNodesWithText("Link")
        buttons.onLast().performClick()
        compose.waitForIdle()
        assertEquals(listOf("hash-1" to 3L), linked)
    }

    @Test
    fun aReceiptWithOneCandidateHasNoOthersButton() {
        screen(listOf(ReceiptImportFixtures.single))
        assertTrue(compose.onAllNodes(hasText("Other candidates", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theReasonsNameTheLunchCardAmount() {
        screen(listOf(ReceiptImportFixtures.suggestion))
        compose.onNodeWithText("€15.00 paid by lunch card", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Date in bank label", substring = true).assertIsDisplayed()
    }

    @Test
    fun unlinkAsksFirstAndThenUnlinks() {
        var unlinked = 0
        compose.setContent { IdeasTheme { ReceiptInfoBlock(ReceiptImportFixtures.info, "EUR", onUnlink = { unlinked++ }) } }
        compose.onNodeWithText("Receipt linked").assertIsDisplayed()
        compose.onNodeWithText("Unlink").performClick()
        assertEquals(0, unlinked)
        compose.onNodeWithText("Unlink this receipt?").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(0, unlinked)
        compose.onNodeWithText("Unlink").performClick()
        compose.onAllNodesWithText("Unlink").onLast().performClick()
        assertEquals(1, unlinked)
    }

    @Test
    fun aReceiptWithoutALinkHasNoUnlink() {
        compose.setContent { IdeasTheme { ReceiptInfoBlock(ReceiptImportFixtures.info.copy(bankTxId = null), "EUR", onUnlink = {}) } }
        compose.onNodeWithText("Receipt details").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasText("Unlink")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun folderSettingsDriveTheirActions() {
        val calls = mutableListOf<String>()
        var state by androidx.compose.runtime.mutableStateOf(ReceiptFolderState(treeUri = "content://x/tree/primary%3AReceipts", status = ReceiptFolderStatus.OK))
        compose.setContent {
            IdeasTheme {
                ReceiptFolderSection(
                    state = state,
                    onPick = { calls += "pick" },
                    onRemove = { calls += "remove" },
                    onCheckNow = { calls += "check" },
                    onAuto = { calls += "auto:$it"; state = state.copy(autoCheck = it) },
                )
            }
        }
        compose.onNodeWithText("Watching: Receipts").assertIsDisplayed()
        compose.onNodeWithText("Change folder").performClick()
        compose.onNodeWithText("Check now").performClick()
        compose.onNodeWithText("Check automatically").performClick()
        compose.onNodeWithText("Stop watching").performClick()
        assertEquals(listOf("pick", "check", "remove"), calls.filter { !it.startsWith("auto") })
    }

    @Test
    fun aLostFolderShowsTheWarningAndCannotBeChecked() {
        compose.setContent {
            IdeasTheme {
                ReceiptFolderSection(ReceiptFolderState(treeUri = "content://x/tree/primary%3AReceipts", status = ReceiptFolderStatus.NEEDS_REPICK), {}, {}, {}, {})
            }
        }
        compose.onNodeWithText("Access to the folder was lost", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Check now").assertIsNotEnabled()
    }
}
