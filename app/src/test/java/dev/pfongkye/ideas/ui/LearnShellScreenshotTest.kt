package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnRecommended
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.LearningDefaults
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.learn.ui.LearnActions
import dev.pfongkye.ideas.learn.ui.LearnAllowCloudDialog
import dev.pfongkye.ideas.learn.ui.LearnDeleteAllDialog
import dev.pfongkye.ideas.learn.ui.LearnEditorState
import dev.pfongkye.ideas.learn.ui.LearnFirstUseDialog
import dev.pfongkye.ideas.learn.ui.LearnFirstUseUi
import dev.pfongkye.ideas.learn.ui.LearnModule
import dev.pfongkye.ideas.learn.ui.LearnProfileItem
import dev.pfongkye.ideas.learn.ui.LearnSettingsActions
import dev.pfongkye.ideas.learn.ui.LearnSettingsScreen
import dev.pfongkye.ideas.learn.ui.LearnSettingsUi
import dev.pfongkye.ideas.learn.ui.LearnState
import dev.pfongkye.ideas.learn.ui.LearnStepUi
import dev.pfongkye.ideas.modules.AppModule
import dev.pfongkye.ideas.modules.ModuleTabs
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
 * Screenshots of the Learn shell (step 1) in English and French. Skipped unless Gradle is run with -Pscreenshots. A
 * separate class from `ScreenshotTest` so the two can change independently.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnShellScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val camille = LearnProfileItem("c", "Camille", LearnAvatar.TEAL, LearnerKind.CHILD, "CM2", ContentLanguage.FR)
    private val ana = LearnProfileItem("a", "Ana Martin", LearnAvatar.BLUE, LearnerKind.ADULT, "Master 1", ContentLanguage.EN)
    private val leo = LearnProfileItem("l", "Léo", LearnAvatar.ORANGE, LearnerKind.CHILD, "", ContentLanguage.FR)

    private fun steps(kind: LearnerKind) = LearnStep.entries.map { step ->
        val choice = LearnRecommended.defaultFor(step, kind)
        val status = when {
            choice.provider == LearnProvider.OFF -> LearnAiDecision.Blocked(LearnBlock.STEP_OFF)
            choice.provider == LearnProvider.ON_DEVICE -> LearnAiDecision.UseDevice
            step == LearnStep.CARD_GENERATION -> LearnAiDecision.NeedsFirstUse(Provider.OPENROUTER, choice.model)
            step == LearnStep.TREE_SCAFFOLDING -> LearnAiDecision.Blocked(LearnBlock.MISSING_KEY)
            else -> LearnAiDecision.UseCloud(Provider.OPENROUTER, choice.model)
        }
        LearnStepUi(step, choice.provider, choice.model, LearnRecommended.recommended(step, choice.provider), status)
    }

    private fun adultSettings(global: Boolean = false, privacy: ModulePrivacy = ModulePrivacy.FOLLOW, cloud: CloudAllowed = CloudAllowed.Yes) =
        LearnSettingsUi(privacy, cloud, global, steps(LearnerKind.ADULT), LearningDefaults.forKind(LearnerKind.ADULT))

    private val childSettings = LearnSettingsUi(
        ModulePrivacy.ON_DEVICE_ONLY, CloudAllowed.No(CloudBlockReason.MODULE_ON_DEVICE_ONLY), false,
        steps(LearnerKind.CHILD), LearningDefaults.forKind(LearnerKind.CHILD),
    )

    private val keySaved = Provider.entries.associateWith { it == Provider.OPENROUTER }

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

    private fun shoot(name: String, lang: String, height: Int = 800, content: @Composable () -> Unit) {
        setUp(lang, height, content)
        compose.onRoot().captureRoboImage(out(name, lang))
    }

    private fun shootDialog(name: String, lang: String, content: @Composable () -> Unit) {
        setUp(lang, 900, content)
        compose.onNode(isDialog()).captureRoboImage(out(name, lang))
    }

    private fun picker(lang: String) = shoot("profile-picker", lang) {
        LearnModule(LearnState(loaded = true, profiles = listOf(ana, camille, leo)), LearnActions())
    }

    @Test fun pickerEn() = picker("en")
    @Test fun pickerFr() = picker("fr")

    private fun pickerEmpty(lang: String) = shoot("profile-picker-empty", lang) { LearnModule(LearnState(loaded = true), LearnActions()) }

    @Test fun pickerEmptyEn() = pickerEmpty("en")
    @Test fun pickerEmptyFr() = pickerEmpty("fr")

    private fun editorNew(lang: String) = shoot("profile-new-child", lang, height = 900) {
        LearnModule(LearnState(loaded = true, profiles = listOf(ana), editor = LearnEditorState(null)), LearnActions())
    }

    @Test fun editorNewEn() = editorNew("en")
    @Test fun editorNewFr() = editorNew("fr")

    private fun editorEdit(lang: String) = shoot("profile-edit", lang, height = 900) {
        LearnModule(LearnState(loaded = true, profiles = listOf(camille), editor = LearnEditorState("c")), LearnActions())
    }

    @Test fun editorEditEn() = editorEdit("en")
    @Test fun editorEditFr() = editorEdit("fr")

    private fun home(lang: String) = shoot("home", lang) {
        LearnModule(LearnState(loaded = true, profiles = listOf(camille), activeId = "c"), LearnActions())
    }

    @Test fun homeEn() = home("en")
    @Test fun homeFr() = home("fr")

    private fun deleteProfile(lang: String) {
        setUp(lang, 900) {
            LearnModule(LearnState(loaded = true, profiles = listOf(camille), editor = LearnEditorState("c")), LearnActions())
        }
        compose.onNodeWithText(if (lang == "en") "Delete profile" else "Supprimer le profil").performClick()
        compose.onNode(isDialog()).captureRoboImage(out("profile-delete-warning", lang))
    }

    @Test fun deleteProfileEn() = deleteProfile("en")
    @Test fun deleteProfileFr() = deleteProfile("fr")

    private fun settingsAdult(lang: String) = shoot("settings-adult", lang, height = 3200) {
        LearnSettingsScreen(
            LearnState(loaded = true, profiles = listOf(ana, camille), activeId = "a", settings = adultSettings(), keySaved = keySaved, copiedKeys = 1),
            LearnSettingsActions(),
        )
    }

    @Test fun settingsAdultEn() = settingsAdult("en")
    @Test fun settingsAdultFr() = settingsAdult("fr")

    private fun settingsChild(lang: String) = shoot("settings-child", lang, height = 3200) {
        LearnSettingsScreen(
            LearnState(loaded = true, profiles = listOf(ana, camille), activeId = "c", settings = childSettings, keySaved = keySaved),
            LearnSettingsActions(),
        )
    }

    @Test fun settingsChildEn() = settingsChild("en")
    @Test fun settingsChildFr() = settingsChild("fr")

    private fun settingsBlocked(lang: String) = shoot("settings-global-blocks", lang, height = 1500) {
        LearnSettingsScreen(
            LearnState(
                loaded = true, profiles = listOf(ana), activeId = "a", keySaved = keySaved,
                settings = adultSettings(global = true, cloud = CloudAllowed.No(CloudBlockReason.GLOBAL_SWITCH)).let { s ->
                    s.copy(steps = s.steps.map { it.copy(status = if (it.provider == LearnProvider.OFF) it.status else LearnAiDecision.Blocked(LearnBlock.GLOBAL_SWITCH)) })
                },
            ),
            LearnSettingsActions(),
        )
    }

    @Test fun settingsBlockedEn() = settingsBlocked("en")
    @Test fun settingsBlockedFr() = settingsBlocked("fr")

    private fun settingsNoProfile(lang: String) = shoot("settings-no-profile", lang, height = 1500) {
        LearnSettingsScreen(LearnState(loaded = true, keySaved = keySaved), LearnSettingsActions())
    }

    @Test fun settingsNoProfileEn() = settingsNoProfile("en")
    @Test fun settingsNoProfileFr() = settingsNoProfile("fr")

    private fun allowCloud(lang: String) = shootDialog("privacy-allow-cloud-dialog", lang) { LearnAllowCloudDialog({}, {}) }

    @Test fun allowCloudEn() = allowCloud("en")
    @Test fun allowCloudFr() = allowCloud("fr")

    private fun firstUse(lang: String) = shootDialog("privacy-first-cloud-use-dialog", lang) {
        LearnFirstUseDialog(LearnFirstUseUi(LearnStep.CARD_GENERATION, Provider.OPENROUTER, "example/model-a", 0.0018), {}, {})
    }

    @Test fun firstUseEn() = firstUse("en")
    @Test fun firstUseFr() = firstUse("fr")

    private fun firstUseUnknown(lang: String) = shootDialog("privacy-first-cloud-use-unknown-cost", lang) {
        LearnFirstUseDialog(LearnFirstUseUi(LearnStep.DOCUMENT_READING, Provider.OPENAI, "typed-by-user", null), {}, {})
    }

    @Test fun firstUseUnknownEn() = firstUseUnknown("en")
    @Test fun firstUseUnknownFr() = firstUseUnknown("fr")

    private fun deleteAll(lang: String) = shootDialog("delete-all-dialog", lang) { LearnDeleteAllDialog({}, {}) }

    @Test fun deleteAllEn() = deleteAll("en")
    @Test fun deleteAllFr() = deleteAll("fr")

    private fun modules(lang: String) = shoot("settings-modules-learn-on", lang, height = 1000) {
        ModulesScreen(setOf(AppModule.LEARN.id), { _, _ -> }, {})
    }

    @Test fun modulesEn() = modules("en")
    @Test fun modulesFr() = modules("fr")

    private fun tab(lang: String) = shoot("learn-tab-with-bar", lang, height = 800) {
        ModuleHost(
            ModuleTabs.visible(setOf(AppModule.LEARN.id)), AppModule.LEARN, showBar = true, onSelect = {}, notes = {}, pdf = {},
            learn = { LearnModule(LearnState(loaded = true, profiles = listOf(ana, camille, leo)), LearnActions()) },
        )
    }

    @Test fun tabEn() = tab("en")
    @Test fun tabFr() = tab("fr")
}
