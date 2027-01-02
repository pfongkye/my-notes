package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.openrouter.CloudModel
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.ui.LearnDefaultsEditScreen
import dev.pfongkye.ideas.learn.ui.LearnModelBrowser
import dev.pfongkye.ideas.learn.ui.LearnSettingsActions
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
 * Screenshots of the Learn model browser (allowed by the module while the global switch is on, blocked by the module)
 * and of the learning defaults edit screen. Skipped unless Gradle is run with -Pscreenshots. Own class so the existing
 * screenshot tests stay as they are.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnModelBrowserScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val models = listOf(
        CloudModel("qwen/qwen3.7-flash", "Qwen: Qwen3.7 Flash", 3e-8, 1.3e-7, 1_000_000),
        CloudModel("google/gemini-2.5-flash-lite", "Google: Gemini 2.5 Flash Lite", 1e-7, 4e-7, 1_048_576),
        CloudModel("google/gemma-4-26b-a4b-it:free", "Google: Gemma 4 26B (free)", 0.0, 0.0, 262_144),
    )

    private fun shoot(name: String, lang: String, height: Int, content: @Composable () -> Unit) {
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
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        compose.onRoot().captureRoboImage(File(dir, "$name-$lang.png").path)
    }

    private fun allowed(lang: String) = shoot("model-browser-allowed-by-module-global-on", lang, 900) {
        LearnModelBrowser(
            BrowserState(Capability.STRUCTURING, models, fetchedAtMillis = 1_767_000_000_000L),
            CloudAllowed.Yes,
            LearnSettingsActions(),
        )
    }

    @Test fun allowedEn() = allowed("en")
    @Test fun allowedFr() = allowed("fr")

    private fun blocked(lang: String) = shoot("model-browser-blocked-by-module", lang, 700) {
        LearnModelBrowser(
            BrowserState(Capability.STRUCTURING, error = BrowserError.BLOCKED),
            CloudAllowed.No(CloudBlockReason.MODULE_ON_DEVICE_ONLY),
            LearnSettingsActions(),
        )
    }

    @Test fun blockedEn() = blocked("en")
    @Test fun blockedFr() = blocked("fr")

    private fun edit(kind: LearnerKind, lang: String) =
        shoot("defaults-edit-${kind.name.lowercase()}", lang, 2450) {
            LearnDefaultsEditScreen(kind, LearningDefaults.forKind(kind), denied = false, onSave = {}, onReset = {}, onClose = {})
        }

    @Test fun editAdultEn() = edit(LearnerKind.ADULT, "en")
    @Test fun editAdultFr() = edit(LearnerKind.ADULT, "fr")
    @Test fun editChildEn() = edit(LearnerKind.CHILD, "en")
    @Test fun editChildFr() = edit(LearnerKind.CHILD, "fr")
}
