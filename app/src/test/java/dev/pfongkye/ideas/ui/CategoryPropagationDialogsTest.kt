package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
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

/** The offer and conflict dialogs of the category propagation: behaviour in English, screenshots in English and French. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-rUS-w360dp-h800dp-xxhdpi")
class CategoryPropagationDialogsTest {
    @get:Rule
    val compose = createComposeRule()

    private val rows = listOf(
        SimilarRow("Boulangerie Paul", "Mar 2, 2025", "€4.20"),
        SimilarRow("CB BOULANGERIE PAUL", "Feb 27, 2025", "€3.10"),
        SimilarRow("Boulangerie Paul", "Feb 11, 2025", "€5.60"),
    )
    private val choices = listOf(CategoryChoice(1, "Food", 1), CategoryChoice(4, "Transport", 3), CategoryChoice(6, "Leisure", 1))

    @Test
    fun offerShowsCountCategoryAndRowsAndApplies() {
        var applied = 0
        var dismissed = 0
        compose.setContent { IdeasTheme { CategoryOfferDialog("Food", rows, { applied++ }, { dismissed++ }) } }
        compose.onNodeWithText("Apply Food to 3 similar expenses?").assertIsDisplayed()
        compose.onNodeWithText("Mar 2, 2025 · €4.20").assertIsDisplayed()
        compose.onNodeWithText("Apply").performClick()
        compose.onNodeWithText("No thanks").performClick()
        assertEquals(1, applied)
        assertEquals(1, dismissed)
    }

    @Test
    fun conflictListsCategoriesWithCountsAndLetsThePickOrKeep() {
        var picked = -1L
        var kept = 0
        compose.setContent { IdeasTheme { CategoryConflictDialog("Uber", choices, 2, { picked = it }, { kept++ }) } }
        compose.onNodeWithText("Food (1)").assertIsDisplayed()
        compose.onNodeWithText("2 similar expenses without a category will follow your choice.").assertIsDisplayed()
        compose.onNodeWithText("Transport (3)").performClick()
        compose.onNodeWithText("Keep as they are").performClick()
        assertEquals(4L, picked)
        assertEquals(1, kept)
    }

    private fun shoot(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h800dp")
            compose.setContent { IdeasTheme { content() } }
            compose.onNode(isDialog()).captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    @Test
    fun shootOffer() = shoot("category-offer") { CategoryOfferDialog("Food", rows, {}, {}) }

    @Test
    fun shootConflict() = shoot("category-conflict") { CategoryConflictDialog("Uber", choices, 2, {}, {}) }
}
