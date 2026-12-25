package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchSnippet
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
 * Renders the hidden archived and completed cards states into docs/pr-screenshots/hide-archived-completed, in
 * English and French. Skipped unless Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class HiddenScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_780_000_000_000L
    private val day = 86_400_000L
    private val attach = AttachActions({}, {}, {})

    private val active = listOf(
        CardListItem("1", "Offline-first sync for the notes app", "Use a local queue and replay it.", listOf("sync"), now, CardStatus.INBOX),
        CardListItem("2", "Weekend trip to Lyon", "Things to sort out before leaving.", listOf("trip"), now - day, CardStatus.KEPT, CardKind.TODO, 1, 4),
    )
    private val hidden = listOf(
        CardListItem("3", "Renew the passport", "Appointment at the town hall.", listOf("admin"), now - 2 * day, CardStatus.KEPT, CardKind.TODO, 2, 2),
        CardListItem("4", "Old logo ideas", "Sketches from last year.", listOf("design"), now - 9 * day, CardStatus.ARCHIVED),
        CardListItem("5", "Meeting notes, product review", "Decisions and open points.", listOf("work"), now - 12 * day, CardStatus.ARCHIVED, CardKind.NOTE),
    )

    private fun shoot(name: String, height: Int, before: () -> Unit = {}, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h${height}dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.0f)) {
                        Box(Modifier.size(360.dp, height.dp)) { content() }
                    }
                }
            }
            before()
            compose.onRoot().captureRoboImage(File(dir, "$name-$lang.png").path)
        }
    }

    private fun library(cards: List<CardListItem>) = @Composable {
        LibraryScreen(false, 0, null, cards, emptyList(), null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {})
    }

    private fun tap(label: Int) {
        // The saved state of the English pass can come back in the French pass, so only tap a chip that is not selected.
        val node = compose.onNodeWithText(RuntimeEnvironment.getApplication().getString(label))
        if (node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected) != true) node.performClick()
        compose.waitForIdle()
    }

    @Test
    fun libraryHidesArchivedAndCompleted() = shoot("library-hidden-hint", 800, content = library(active + hidden))

    @Test
    fun libraryShowsThemWithTheChip() =
        shoot("library-hidden-shown", 800, before = { tap(R.string.filter_archived_completed) }, content = library(active + hidden))

    @Test
    fun libraryEmptyWhenEverythingIsHidden() = shoot("library-all-hidden", 700, content = library(hidden))

    private fun result(card: CardListItem, field: MatchField, text: String) =
        SearchResult(SearchHit(card.id, now, 10, listOf(field)), SearchSnippet(field, text, emptyList()))

    private fun search(state: SearchUiState, cards: List<CardListItem>) = @Composable {
        LibraryScreen(
            false, 0, null, cards, emptyList(), null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
            search = SearchUi(state, emptyList(), {}, {}, {}),
        )
    }

    private val keywordResults = listOf(
        result(active[1], MatchField.TITLE, "Weekend trip to Lyon"),
        result(hidden[0], MatchField.TITLE, "Renew the passport"),
        result(hidden[1], MatchField.TITLE, "Old logo ideas"),
    )

    @Test
    fun searchWithTheFilterOff() = shoot(
        "search-hidden-off", 640,
        content = search(SearchUiState(query = "the", results = keywordResults.take(1), loaded = true), active + hidden),
    )

    @Test
    fun searchWithTheFilterOn() = shoot(
        "search-hidden-on", 640,
        content = search(
            SearchUiState(query = "the", filters = FilterState(includeHidden = true), results = keywordResults, loaded = true),
            active + hidden,
        ),
    )
}
