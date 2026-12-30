package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.LanguageChoice
import org.junit.Assert.assertEquals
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
import java.time.ZoneOffset

/** The status line of the bank card, the card itself in each state and the Bank sync row of Settings. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
class BankEntryTest {
    @get:Rule
    val compose = createComposeRule()

    private val noon = LocalDate.of(2025, 3, 14).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test
    fun notSetUpWhenNoBankIsLinked() {
        assertEquals(BankStatus.NotSetUp, BankStatus.of(BankEntryState(connected = false, lastSyncAt = noon), 3, ZoneOffset.UTC))
    }

    @Test
    fun connectedNeverSynced() {
        assertEquals(BankStatus.Connected(null, 0), BankStatus.of(BankEntryState(connected = true), 0, ZoneOffset.UTC))
    }

    @Test
    fun connectedWithDraftsKeepsTheSyncDay() {
        assertEquals(
            BankStatus.Connected(LocalDate.of(2025, 3, 14), 4),
            BankStatus.of(BankEntryState(connected = true, lastSyncAt = noon), 4, ZoneOffset.UTC),
        )
    }

    @Test
    fun syncDayFollowsTheZone() {
        val late = LocalDate.of(2025, 3, 14).atTime(23, 30).toInstant(ZoneOffset.UTC).toEpochMilli()
        val status = BankStatus.of(BankEntryState(connected = true, lastSyncAt = late), 0, ZoneOffset.ofHours(2)) as BankStatus.Connected
        assertEquals(LocalDate.of(2025, 3, 15), status.lastSyncDay)
    }

    @Test
    fun cardOpensOnTapAndOffersSyncOnlyWhenConnected() {
        var opened = 0
        var synced = 0
        compose.setContent { IdeasTheme { BankEntryCard(BankStatus.NotSetUp, false, { opened++ }, { synced++ }) } }
        compose.onNodeWithText("Not set up. Tap to link your bank.").assertIsDisplayed().performClick()
        compose.onAllNodesWithText("Sync now").assertCountEquals(0)
        assertEquals(1, opened)
    }

    @Test
    fun connectedCardShowsStatusAndSyncNow() {
        var opened = 0
        var synced = 0
        compose.setContent {
            IdeasTheme { BankEntryCard(BankStatus.Connected(LocalDate.of(2025, 3, 14), 2), false, { opened++ }, { synced++ }) }
        }
        compose.onNodeWithText("2 drafts waiting", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sync now").performClick()
        assertEquals(1, synced)
        assertEquals(0, opened)
    }

    @Test
    fun settingsHasABankSyncRowThatOpensTheScreen() {
        var opened = 0
        val state = SettingsUiState(
            onDeviceOnly = false,
            speechToText = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "m"),
            imageReading = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "m"),
            structuring = CapabilityState(ProcessingMode.CLOUD, Provider.OPENAI, "m"),
            keySaved = mapOf(Provider.GEMINI to true, Provider.OPENAI to false),
        )
        val actions = SettingsActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {}, onOpenBank = { opened++ })
        compose.setContent { IdeasTheme { SettingsScreen(state, false, null, LanguageChoice.AUTO, LanguageChoice.FR, actions) } }
        compose.onNodeWithText("Bank sync").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    private fun shoot(name: String, status: BankStatus, syncing: Boolean = false) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h200dp")
            compose.setContent { IdeasTheme { Box(Modifier.width(360.dp).padding(8.dp)) { BankEntryCard(status, syncing, {}, {}) } } }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    @Test
    fun shootNotSetUp() = shoot("bank-entry-not-set-up", BankStatus.NotSetUp)

    @Test
    fun shootNeverSynced() = shoot("bank-entry-never-synced", BankStatus.Connected(null, 0))

    @Test
    fun shootWithDrafts() = shoot("bank-entry-drafts", BankStatus.Connected(LocalDate.of(2025, 3, 14), 3))

    @Test
    fun shootSyncing() = shoot("bank-entry-syncing", BankStatus.Connected(LocalDate.of(2025, 3, 14), 3), syncing = true)
}
