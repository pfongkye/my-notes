package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.MatchField
import dev.pfongkye.ideas.data.SearchHit
import dev.pfongkye.ideas.data.SearchSnippet
import dev.pfongkye.ideas.data.SearchSource
import dev.pfongkye.ideas.data.TagCount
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
 * Renders the keyword search states into docs/pr-screenshots/keyword-search, in English and French, on a 360 dp
 * wide screen with the font at 1.3, and once in landscape. Skipped unless Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class SearchScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_780_000_000_000L
    private val day = 86_400_000L

    private val cards = listOf(
        CardListItem("a", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.", listOf("sync", "android"), now, CardStatus.INBOX),
        CardListItem("b", "Weekly review ritual", "Ten minutes on Sunday to sort the inbox.", listOf("habits"), now - day, CardStatus.KEPT),
        CardListItem("c", "Whiteboard sketch of the sync flow", "A diagram of the queue and the server.", listOf("sync"), now - 3 * day, CardStatus.KEPT),
    )
    private val tags = listOf(TagCount(1, "android", 4), TagCount(2, "habits", 2), TagCount(3, "sync", 7), TagCount(4, "voyage-en-famille-été", 1))

    private fun hit(id: String, vararg fields: MatchField) = SearchHit(id, now, 10, fields.toList())

    private val results = listOf(
        SearchResult(
            hit("a", MatchField.TITLE, MatchField.TRANSCRIPT),
            SearchSnippet(MatchField.TITLE, "Offline-first sync for the notes app", listOf(14..17)),
        ),
        SearchResult(
            hit("c", MatchField.DIAGRAM, MatchField.IMAGE_TEXT, MatchField.TAG, MatchField.NOTE),
            SearchSnippet(MatchField.IMAGE_TEXT, "...queue and server, then sync again when the network is back...", listOf(26..29)),
        ),
    )

    private fun screen(state: SearchUiState, counts: List<TagCount> = tags): @Composable () -> Unit = {
        LibraryScreen(
            false, 0, null, cards, listOf(CaptureItem("p", now, dev.pfongkye.ideas.data.CaptureStatus.QUEUED, null, 42_000, null)),
            null, { QueuedReason.WAITING }, AttachActions({}, {}, {}),
            {}, {}, {}, {}, {}, {}, {},
            search = SearchUi(state, counts, {}, {}, {}),
        )
    }

    private fun show(width: Int, height: Int, fontScale: Float, lang: String, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
        compose.setContent {
            IdeasTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                    Box(Modifier.size(width.dp, height.dp)) { content() }
                }
            }
        }
    }

    private fun dir(): File {
        assumeTrue(System.getProperty("screenshots") == "true")
        return File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
    }

    private val openLabel = mapOf("en" to "Search", "fr" to "Rechercher")

    /** [steps] runs after the screen is shown and returns what to photograph: the whole screen or the open dialog. */
    private fun shoot(
        name: String, state: SearchUiState, width: Int = 360, height: Int = 800, fontScale: Float = 1.3f,
        openField: Boolean = false, dialog: Boolean = false, steps: (String) -> Unit = {},
    ) {
        val out = dir()
        for (lang in listOf("en", "fr")) {
            show(width, height, fontScale, lang, screen(state))
            // The open state is saved, so the second language can start with the field already open.
            val closed = compose.onAllNodesWithContentDescription(openLabel.getValue(lang)).fetchSemanticsNodes().isNotEmpty()
            if (openField && closed) compose.onNodeWithContentDescription(openLabel.getValue(lang)).performClick()
            steps(lang)
            val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
            node.captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    @Test
    fun searchField() = shoot("search-field", SearchUiState(loaded = true), openField = true)

    @Test
    fun searchResults() = shoot("search-results", SearchUiState(query = "sync", results = results, loaded = true))

    @Test
    fun searchResultsLandscape() =
        shoot("search-results-landscape", SearchUiState(query = "sync", results = results, loaded = true), width = 800, height = 360)

    @Test
    fun searchNoResults() = shoot("search-no-results", SearchUiState(query = "zebra", loaded = true))

    @Test
    fun searchActiveFilterNoQuery() = shoot(
        "search-filter-without-query",
        SearchUiState(
            filters = FilterState(statuses = setOf(CardStatus.KEPT), tagIds = setOf(3L), sources = setOf(SearchSource.DRAWING, SearchSource.PHOTO)),
            results = results.drop(1),
            loaded = true,
        ),
    )

    @Test
    fun searchTagPicker() = shoot(
        "search-tag-picker", SearchUiState(query = "sync", filters = FilterState(tagIds = setOf(3L)), results = results, loaded = true),
        dialog = true,
    ) { lang -> compose.onNodeWithText(if (lang == "en") "Tags (1)" else "Étiquettes (1)").performClick() }

    @Test
    fun searchTagPickerLandscape() = shoot(
        "search-tag-picker-landscape", SearchUiState(query = "sync", results = results, loaded = true),
        width = 800, height = 360, dialog = true,
    ) { lang -> compose.onNodeWithText(if (lang == "en") "Tags" else "Étiquettes").performClick() }

    @Test
    fun searchDatePicker() = shoot(
        "search-date-picker", SearchUiState(query = "sync", results = results, loaded = true), dialog = true,
    ) { lang -> openDatePicker(lang) }

    @Test
    fun searchDatePickerLandscape() = shoot(
        "search-date-picker-landscape", SearchUiState(query = "sync", results = results, loaded = true),
        width = 800, height = 360, dialog = true,
    ) { lang -> openDatePicker(lang) }

    private fun openDatePicker(lang: String) {
        compose.onNodeWithText("Date").performClick()
        compose.onNodeWithText(if (lang == "en") "Custom range..." else "Période personnalisée...").performClick()
        // Let the menu finish closing so it is not in the picture of the dialog.
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
    }
}
