package dev.pfongkye.ideas.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.LanguageChoice
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the screens with fake data into docs/pr-screenshots. Skipped unless Gradle is run with
 * -Pscreenshots, because it writes files and is slow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_780_000_000_000L

    private val cards = listOf(
        CardListItem("1", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.", listOf("sync", "android"), now, CardStatus.INBOX),
        CardListItem("2", "Weekly review ritual", "Ten minutes on Sunday to sort the inbox.", listOf("habits"), now - 86_400_000, CardStatus.KEPT),
    )
    private val pending = listOf(
        CaptureItem("c1", now + 1000, CaptureStatus.QUEUED, null, 42_000, null),
        CaptureItem("c2", now + 2000, CaptureStatus.FAILED, "Provider rejected the API key (HTTP 401)", 65_000, null),
    )
    private val detail = CardDetail(
        card = CardEntity(
            "1", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.",
            "Store every edit in a local queue.\n\nReplay the queue in order when connectivity returns, and keep the server copy as a fallback.",
            CardStatus.INBOX, now, now, "", "structure-v1",
        ),
        tags = listOf("android", "sync"),
        questions = listOf("What happens on conflicting edits?", "How long is the queue kept?"),
        edited = emptySet(),
    )
    private val longDetail = detail.copy(
        card = detail.card.copy(title = "Offline-first sync for the notes app with a local queue and replay on reconnect"),
    )
    private val source = CardSource("c1", now, 42_000, null)
    private val settings = SettingsUiState(
        onDeviceOnly = false,
        speechToText = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "gemini-3.8-flash"),
        imageReading = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "gemini-3.8-flash"),
        structuring = CapabilityState(ProcessingMode.CLOUD, Provider.OPENAI, "gpt-5.4-mini"),
        keySaved = mapOf(Provider.GEMINI to true, Provider.OPENAI to false),
    )
    private val noActions = SettingsActions({}, {}, { _, _ -> }, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {}, {})

    private fun shoot(name: String, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang")
            compose.setContent { IdeasTheme { content() } }
            compose.onRoot().captureRoboImage(File(dir, "$name-$lang.png").path)
        }
    }

    @Test
    fun library() = shoot("library") {
        LibraryScreen(false, 0, null, cards, pending, null, QueuedReason.MISSING_KEY, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun cardStructured() = shoot("card-structured") {
        CardDetailScreen(detail, "So I was thinking about the offline sync...", source, null, {}, {}, { _, _ -> }, {}, {})
    }

    @Test
    fun cardRaw() = shoot("card-raw") {
        CardDetailScreen(
            detail, "So I was thinking about the offline sync, we could keep a local queue and replay it when the network comes back.",
            source, null, {}, {}, { _, _ -> }, {}, {}, initialView = CardView.RAW,
        )
    }

    @Test
    fun cardLongTitleStructured() = shoot("card-structured") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {})
    }

    @Test
    fun cardLongTitleEdit() = shoot("card-edit") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {}, initialEditing = true)
    }

    @Test
    fun cardLongTitleRaw() = shoot("card-raw") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {}, initialView = CardView.RAW)
    }

    @Test
    fun settingsScreen() = shoot("settings") {
        SettingsScreen(settings, false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }
}
