package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.data.EmbeddingKind
import dev.pfongkye.ideas.data.ExpenseCategoryEntity
import dev.pfongkye.ideas.expenses.MonthRange
import dev.pfongkye.ideas.expenses.search.ExpenseSearchHit
import dev.pfongkye.ideas.expenses.search.MatchReason
import dev.pfongkye.ideas.expenses.search.SearchMode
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
import java.time.YearMonth

/**
 * Renders the expense search states into the screenshotDir (docs/pr-screenshots/expenses-semantic-search), in English and French, on a
 * 360 dp wide screen with the font at 1.3. Skipped unless Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ExpenseSearchScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val day = LocalDate.of(2026, 3, 14).toEpochDay()

    private fun hit(kind: EmbeddingKind, id: Long, title: String, amount: Long, d: Long, why: MatchReason) =
        ExpenseSearchHit(kind, id, title, title, d, amount, "EUR", if (kind == EmbeddingKind.BANK) null else id, why)

    private val grouped = listOf(
        ExpenseSearchGroup(
            EmbeddingKind.EXPENSE,
            listOf(
                hit(EmbeddingKind.EXPENSE, 1, "Starbucks", 480, day, MatchReason.BOTH),
                hit(EmbeddingKind.EXPENSE, 2, "Café de la gare", 320, day - 9, MatchReason.MEANING),
            ),
        ),
        ExpenseSearchGroup(EmbeddingKind.PRODUCT, listOf(hit(EmbeddingKind.PRODUCT, 3, "Espresso beans", 1_190, day - 20, MatchReason.MEANING))),
        ExpenseSearchGroup(EmbeddingKind.BANK, listOf(hit(EmbeddingKind.BANK, 4, "Coffee Corner Paris", 410, day - 2, MatchReason.KEYWORD))),
    )
    private val keywordOnly = listOf(
        ExpenseSearchGroup(EmbeddingKind.EXPENSE, listOf(hit(EmbeddingKind.EXPENSE, 1, "Coffee beans", 1_190, day, MatchReason.KEYWORD))),
        ExpenseSearchGroup(EmbeddingKind.BANK, listOf(hit(EmbeddingKind.BANK, 4, "Coffee Corner Paris", 410, day - 2, MatchReason.KEYWORD))),
    )

    private fun shoot(name: String, content: @Composable () -> Unit, width: Int = 360, height: Int = 800) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.size(width.dp, height.dp)) { content() }
                    }
                }
            }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    private val categories = listOf(
        ExpenseCategoryEntity(id = 1, name = "Food", iconKey = "x", color = 0xFFE57373.toInt(), sort = 0, builtin = true, key = "Food"),
        ExpenseCategoryEntity(id = 2, name = "Groceries", iconKey = "x", color = 0xFF81C784.toInt(), sort = 1, builtin = true, key = "Groceries"),
        ExpenseCategoryEntity(id = 3, name = "Transport", iconKey = "x", color = 0xFF64B5F6.toInt(), sort = 2, builtin = true, key = "Transport"),
        ExpenseCategoryEntity(id = 4, name = "Leisure", iconKey = "x", color = 0xFFBA68C8.toInt(), sort = 3, builtin = true, key = "Leisure"),
    )

    private fun screen(state: ExpenseSearchUiState): @Composable () -> Unit = { ExpenseSearchScreen(state, categories = categories) }

    @Test
    fun hybridResultsGrouped() = shoot(
        "hybrid-results",
        screen(ExpenseSearchUiState(query = "coffee", groups = grouped, mode = SearchMode.HYBRID, loaded = true, indexed = 40, total = 40)),
    )

    @Test
    fun categoryFilterAllCategories() = shoot(
        "category-filter-all",
        screen(ExpenseSearchUiState(query = "coffee", groups = grouped, mode = SearchMode.HYBRID, loaded = true, indexed = 40, total = 40)),
    )

    @Test
    fun categoryFilterWithTwoSelected() = shoot(
        "category-filter-selected",
        screen(
            ExpenseSearchUiState(
                query = "coffee", filter = ExpenseSearchFilterState(categoryIds = setOf(1L, 4L)),
                groups = grouped.take(1), mode = SearchMode.HYBRID, loaded = true, indexed = 40, total = 40,
            ),
        ),
    )

    @Test
    fun keywordOnlyBecauseTheModelIsOff() = shoot(
        "keyword-only-off",
        screen(ExpenseSearchUiState(query = "coffee", groups = keywordOnly, mode = SearchMode.KEYWORD_ONLY_OFF, loaded = true)),
    )

    @Test
    fun cloudConsentCard() = shoot(
        "cloud-consent",
        screen(
            ExpenseSearchUiState(
                query = "coffee", groups = keywordOnly, mode = SearchMode.KEYWORD_NEEDS_CLOUD_CONSENT, loaded = true,
                cloud = CloudTarget("Gemini", "gemini-embedding-001"),
            ),
        ),
    )

    @Test
    fun buildingTheIndex() = shoot(
        "building-index",
        screen(ExpenseSearchUiState(query = "coffee", groups = keywordOnly, mode = SearchMode.KEYWORD_ONLY_BUILDING, loaded = true, indexed = 12, total = 40)),
    )

    @Test
    fun noResults() = shoot(
        "no-results",
        screen(ExpenseSearchUiState(query = "zebra", mode = SearchMode.HYBRID, loaded = true, indexed = 40, total = 40, cloud = CloudTarget("Gemini", "gemini-embedding-001"))),
    )

    /** The top bar with the search icon next to the three text buttons, to check that it still fits at this width and font. */
    @Test
    fun homeTopBarWithTheSearchIcon() = shoot(
        "home-search-icon",
        { ExpensesHome(ExpensesState(month = MonthRange(YearMonth.of(2026, 3)))) },
        height = 500,
    )
}
