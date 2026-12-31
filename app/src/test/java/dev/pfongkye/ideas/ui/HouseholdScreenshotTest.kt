package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.data.ExpenseEntity
import dev.pfongkye.ideas.sync.DuplicatePair
import dev.pfongkye.ideas.sync.HouseholdDevice
import dev.pfongkye.ideas.sync.HouseholdErrorKind
import dev.pfongkye.ideas.sync.HouseholdUiState
import dev.pfongkye.ideas.sync.SyncPhase
import dev.pfongkye.ideas.sync.SyncProgress
import dev.pfongkye.ideas.sync.SyncSummary
import dev.pfongkye.ideas.sync.WireExpense
import dev.pfongkye.ideas.sync.WireLine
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

/**
 * Renders the household sync screens into docs/pr-screenshots/household-sync, in English and French. Skipped unless Gradle
 * is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class HouseholdScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val noActions = HouseholdActions()
    private val devices = listOf(
        HouseholdDevice("d1", "Anna's phone", 1_742_000_000_000L),
        HouseholdDevice("d2", "Tablet", 1_741_900_000_000L),
        HouseholdDevice("d3", "Leo's Pixel", null),
    )

    private fun day(d: Int) = LocalDate.of(2025, 3, d).toEpochDay()

    private fun line(i: Int, name: String, cents: Long) =
        WireLine(position = i, name = name, quantityMilli = 1000, unitPriceMinor = cents, totalMinor = cents)

    private val pairs = listOf(
        DuplicatePair(
            syncId = "s1",
            incoming = WireExpense(
                syncId = "s1", hlc = "h", amountMinor = 4_285, currency = "EUR", dateDay = day(9), title = "Carrefour Market Lyon",
                lines = listOf(line(0, "Milk", 120), line(1, "Bread", 150), line(2, "Cheese", 540)),
            ),
            local = ExpenseEntity(id = 1, amountMinor = 4_285, currency = "EUR", categoryId = null, title = "Carrefour Market", dateDay = day(8), createdAt = 1),
            localLineCount = 0, receivedAt = 1,
        ),
        DuplicatePair(
            syncId = "s2",
            incoming = WireExpense(
                syncId = "s2", hlc = "h", amountMinor = 1_890, currency = "EUR", dateDay = day(12), title = "Pharmacie du centre",
                lines = listOf(line(0, "Vitamins", 1_890)),
            ),
            local = ExpenseEntity(id = 2, amountMinor = 1_890, currency = "EUR", categoryId = null, title = "Pharmacie centre", dateDay = day(12), createdAt = 2),
            localLineCount = 1, receivedAt = 2,
        ),
    )

    private fun shoot(name: String, lang: String, height: Int, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-w360dp-h${height}dp")
        compose.setContent { IdeasTheme { Box(Modifier.size(360.dp, height.dp)) { content() } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
    }

    private fun screen(state: HouseholdUiState, duplicates: Int = 0, revealed: Boolean = false): @Composable () -> Unit =
        { HouseholdScreen(state, noActions, duplicates, revealed) }

    private val qr = "ideas-household://join?v=1&k=AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCdE"
    private val summary = SyncSummary(devices = 2, added = 5, updated = 3, deleted = 1, held = 2, sent = 7)

    private fun notSetUp(l: String) = shoot("not-set-up", l, 410, content = screen(HouseholdUiState.NotSetUp))
    private fun qrShown(l: String) = shoot("qr-shown", l, 770, screen(HouseholdUiState.ShowingQr(qr), revealed = true))
    private fun paired(l: String) = shoot("paired-3-devices", l, 650, content = screen(HouseholdUiState.Paired(devices)))
    private fun syncing(l: String) = shoot(
        "syncing", l, 380,
        content = screen(HouseholdUiState.Syncing(SyncProgress(SyncPhase.Syncing, "Anna's phone", devicesDone = 1, added = 4, updated = 2, deleted = 0))),
    )
    private fun done(l: String) = shoot("done", l, 860, content = screen(HouseholdUiState.Done(summary, devices), duplicates = 2))
    private fun error(l: String) = shoot("error-permission", l, 420, content = screen(HouseholdUiState.Error(HouseholdErrorKind.PermissionMissing)))
    private fun review(l: String) = shoot("duplicates-review", l, 670) { DuplicatesScreen(pairs, DuplicatesActions()) }
    private fun empty(l: String) = shoot("duplicates-empty", l, 160) { DuplicatesScreen(emptyList(), DuplicatesActions()) }

    @Test fun notSetUpEn() = notSetUp("en")
    @Test fun notSetUpFr() = notSetUp("fr")
    @Test fun qrShownEn() = qrShown("en")
    @Test fun qrShownFr() = qrShown("fr")
    @Test fun pairedEn() = paired("en")
    @Test fun pairedFr() = paired("fr")
    @Test fun syncingEn() = syncing("en")
    @Test fun syncingFr() = syncing("fr")
    @Test fun doneEn() = done("en")
    @Test fun doneFr() = done("fr")
    @Test fun errorEn() = error("en")
    @Test fun errorFr() = error("fr")
    @Test fun reviewEn() = review("en")
    @Test fun reviewFr() = review("fr")
    @Test fun emptyEn() = empty("en")
    @Test fun emptyFr() = empty("fr")
}
