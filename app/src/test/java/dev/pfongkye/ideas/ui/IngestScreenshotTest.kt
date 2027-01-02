package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.learn.ingest.DraftCardItem
import dev.pfongkye.ideas.learn.ingest.IngestActions
import dev.pfongkye.ideas.learn.ingest.IngestFlow
import dev.pfongkye.ideas.learn.ingest.IngestUiState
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
 * Screenshots of the Learn ingestion screens (step 4) in English and French. Skipped unless Gradle is run with
 * -Pscreenshots. The content is invented sample text.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class IngestScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun setUp(lang: String, height: Int, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        RuntimeEnvironment.setQualifiers("+$lang-h${height}dp")
        compose.setContent {
            IdeasTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                    Box(Modifier.width(360.dp)) { content() }
                }
            }
        }
    }

    private fun out(name: String, lang: String) = File(File(System.getProperty("screenshotDir")!!).apply { mkdirs() }, "$name-$lang.png").path

    private fun shoot(name: String, lang: String, height: Int = 900, content: @Composable () -> Unit) {
        setUp(lang, height, content)
        compose.onRoot().captureRoboImage(out(name, lang))
    }

    private fun flow(name: String, lang: String, state: IngestUiState, height: Int = 900) =
        shoot(name, lang, height) { IngestFlow(state, IngestActions()) }

    @Test fun addEn() = flow("add-source", "en", IngestSamples.add)
    @Test fun addFr() = flow("add-source", "fr", IngestSamples.add)

    @Test fun addChildEn() = flow("add-source-child-blocked", "en", IngestSamples.addChild)
    @Test fun addChildFr() = flow("add-source-child-blocked", "fr", IngestSamples.addChild)

    @Test fun previewEn() = flow("preview", "en", IngestSamples.previewState, 1250)
    @Test fun previewFr() = flow("preview", "fr", IngestSamples.previewState, 1250)

    @Test fun reviewEn() = flow("review-list", "en", IngestSamples.review, 1650)
    @Test fun reviewFr() = flow("review-list", "fr", IngestSamples.review, 1650)

    @Test fun reviewChildEn() = flow("review-child-parent-needed", "en", IngestSamples.reviewChild, 1000)

    @Test fun cardEn() = shoot("card-citation-licence", "en", 700) {
        DraftCardItem(IngestSamples.cards[1], IngestSamples.source, editing = false, actions = IngestActions())
    }

    @Test fun cardFr() = shoot("card-citation-licence", "fr", 700) {
        DraftCardItem(IngestSamples.cards[1], IngestSamples.source, editing = false, actions = IngestActions())
    }

    @Test fun shareChooserEn() {
        setUp("en", 900) { ShareTargetDialog(onNotes = {}, onForms = {}, onDismiss = {}, onLearn = {}) }
        compose.onNode(isDialog()).captureRoboImage(out("share-chooser-learn", "en"))
    }

    @Test fun shareChooserFr() {
        setUp("fr", 900) { ShareTargetDialog(onNotes = {}, onForms = {}, onDismiss = {}, onLearn = {}) }
        compose.onNode(isDialog()).captureRoboImage(out("share-chooser-learn", "fr"))
    }
}
