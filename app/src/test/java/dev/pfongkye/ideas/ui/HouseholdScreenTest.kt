package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.pfongkye.ideas.sync.HouseholdDevice
import dev.pfongkye.ideas.sync.HouseholdErrorKind
import dev.pfongkye.ideas.sync.HouseholdUiState
import dev.pfongkye.ideas.sync.SyncPhase
import dev.pfongkye.ideas.sync.SyncProgress
import dev.pfongkye.ideas.sync.SyncSummary
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every state of the household screen renders and its buttons call the right action. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h900dp-xxhdpi")
class HouseholdScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val actions = HouseholdActions(
        onBack = { calls += "back" },
        onCreate = { calls += "create" },
        onScan = { calls += "scan" },
        onSyncNow = { calls += "sync" },
        onCancelSync = { calls += "cancel" },
        onShowQr = { calls += "showQr" },
        onHideQr = { calls += "hideQr" },
        onRotateKey = { calls += "rotate" },
        onLeave = { calls += "leave" },
        onDismiss = { calls += "dismiss" },
        onOpenDuplicates = { calls += "duplicates" },
        onOpenSettings = { calls += "settings" },
    )
    private val devices = listOf(HouseholdDevice("d1", "Anna's phone", 1_700_000_000_000L), HouseholdDevice("d2", "Tablet", null))

    private fun show(state: HouseholdUiState, duplicates: Int = 0, revealed: Boolean = false) = compose.setContent {
        IdeasTheme { HouseholdScreen(state, actions, duplicates, revealed) }
    }

    /** Buttons outside the scrolling column: the top bar and dialogs. */
    private fun press(label: String) = compose.onNodeWithText(label).performClick()

    private fun tap(label: String) = compose.onNodeWithText(label).performScrollTo().performClick()

    @Test
    fun notSetUpOffersCreateAndJoin() {
        show(HouseholdUiState.NotSetUp)
        compose.onNodeWithText("Create a household").assertIsDisplayed()
        tap("Create a household")
        tap("Join by scanning a code")
        assertEquals(listOf("create", "scan"), calls)
    }

    @Test
    fun theQrIsHiddenUntilTapped() {
        show(HouseholdUiState.ShowingQr("ideas-household://join?v=1&k=AAAA"))
        compose.onNodeWithText("Tap to show the code").assertIsDisplayed()
        compose.onNodeWithContentDescription("QR code to join the household").assertDoesNotExist()
        tap("Tap to show the code")
        compose.onNodeWithContentDescription("QR code to join the household").assertIsDisplayed()
        tap("Hide the code")
        compose.onNodeWithText("Tap to show the code").assertIsDisplayed()
    }

    @Test
    fun theQrCanBeShownForScreenshots() {
        show(HouseholdUiState.ShowingQr("ideas-household://join?v=1&k=AAAA"), revealed = true)
        compose.onNodeWithContentDescription("QR code to join the household").assertIsDisplayed()
    }

    @Test
    fun aChangedKeyExplainsThatEveryPhoneMustScan() {
        show(HouseholdUiState.ShowingQr("x", keyChanged = true))
        compose.onNodeWithText("The key was changed.", substring = true).assertIsDisplayed()
        tap("Done")
        assertEquals(listOf("hideQr"), calls)
    }

    @Test
    fun pairedListsDevicesAndOffersTheActions() {
        show(HouseholdUiState.Paired(devices), duplicates = 2)
        compose.onNodeWithText("Anna's phone").assertIsDisplayed()
        compose.onNodeWithText("Never synced").assertIsDisplayed()
        compose.onNodeWithText("2 possible duplicates to review").assertIsDisplayed()
        tap("Review")
        tap("Sync now")
        tap("Add a phone")
        assertEquals(listOf("duplicates", "sync", "showQr"), calls)
    }

    @Test
    fun pairedWithoutDevicesSaysSo() {
        show(HouseholdUiState.Paired(emptyList()))
        compose.onNodeWithText("No phone synced yet.", substring = true).assertIsDisplayed()
    }

    @Test
    fun changingTheKeyAndLeavingAskForConfirmation() {
        show(HouseholdUiState.Paired(devices))
        tap("Remove devices and change the key")
        compose.onNodeWithText("Change the key?").assertIsDisplayed()
        press("Cancel")
        assertEquals(emptyList<String>(), calls)
        tap("Remove devices and change the key")
        press("Change the key")
        tap("Leave household")
        compose.onNodeWithText("Leave the household?").assertIsDisplayed()
        press("Leave")
        assertEquals(listOf("rotate", "leave"), calls)
    }

    @Test
    fun searchingAndSyncingShowProgressAndCancel() {
        show(HouseholdUiState.Syncing(SyncProgress()))
        compose.onNodeWithText("Looking for phones of the household nearby…").assertIsDisplayed()
        tap("Cancel")
        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun syncingNamesThePeerAndCountsWhatCameIn() {
        show(HouseholdUiState.Syncing(SyncProgress(SyncPhase.Syncing, "Anna's phone", devicesDone = 1, added = 3, updated = 2, deleted = 1)))
        compose.onNodeWithText("Syncing with Anna's phone…").assertIsDisplayed()
        compose.onNodeWithText("So far: added 3, updated 2, deleted 1").assertIsDisplayed()
    }

    @Test
    fun doneShowsTheSummaryAndTheDuplicates() {
        show(HouseholdUiState.Done(SyncSummary(devices = 2, added = 5, updated = 1, deleted = 0, held = 1, sent = 4), devices))
        compose.onNodeWithText("Synced with 2 phones").assertIsDisplayed()
        compose.onNodeWithText("Received: added 5, updated 1, deleted 0").assertIsDisplayed()
        compose.onNodeWithText("Sent: 4").assertIsDisplayed()
        compose.onNodeWithText("1 possible duplicate to review").assertIsDisplayed()
    }

    @Test
    fun everyErrorKindHasAMessageThatIsNotEmpty() {
        for (kind in HouseholdErrorKind.entries) {
            val text = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(householdErrorText(kind))
            assertEquals(kind.name, false, text.isBlank())
        }
    }

    @Test
    fun permissionErrorOffersTheSettingsAndRetry() {
        show(HouseholdUiState.Error(HouseholdErrorKind.PermissionMissing))
        tap("Open app settings")
        tap("Retry")
        tap("OK")
        assertEquals(listOf("settings", "sync", "dismiss"), calls)
    }

    @Test
    fun qrErrorsOfferToScanAgain() {
        show(HouseholdUiState.Error(HouseholdErrorKind.InvalidQr))
        compose.onNodeWithText("This is not a household code.").assertIsDisplayed()
        tap("Scan again")
        assertEquals(listOf("scan"), calls)
    }

    @Test
    fun errorsThatNeedAnUpdateOfferNoRetry() {
        show(HouseholdUiState.Error(HouseholdErrorKind.UnsupportedVersion))
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.onNodeWithText("The other phone uses a different version", substring = true).assertIsDisplayed()
    }

    @Test
    fun nothingNearbyOffersRetry() {
        show(HouseholdUiState.Error(HouseholdErrorKind.NothingNearby))
        tap("Retry")
        assertEquals(listOf("sync"), calls)
    }

    @Test
    fun backButtonCallsBack() {
        show(HouseholdUiState.NotSetUp)
        press("Back")
        assertEquals(listOf("back"), calls)
    }
}

