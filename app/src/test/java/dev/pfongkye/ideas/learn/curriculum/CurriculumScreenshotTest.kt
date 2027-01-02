package dev.pfongkye.ideas.learn.curriculum

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumActions
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumHomeScreen
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumMessage
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumPackRow
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumProposeScreen
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumReviewActions
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumReviewScreen
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumStage
import dev.pfongkye.ideas.learn.curriculum.ui.CurriculumUiState
import dev.pfongkye.ideas.learn.curriculum.ui.buildReviewUi
import dev.pfongkye.ideas.ui.IdeasTheme
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the curriculum screens into docs/pr-screenshots/learn/step7-curriculum, in English and French. Skipped unless Gradle runs with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class CurriculumScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, width: Int = 360, height: Int = 780, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
            compose.setContent { IdeasTheme { Box(Modifier.size(width.dp, height.dp)) { content() } } }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    private val example = CurriculumPackRow("fr-education-nationale", "Système éducatif français", 203, indicative = true, user = false)
    private val mine = CurriculumPackRow("tutor-maths", "Tutor maths", 12, indicative = false, user = true)
    private val actions = CurriculumActions()

    private fun draftEditor(withProblem: Boolean): CurriculumEditor {
        val e = CurriculumEditor(CurriculumDraft.empty("mine", "Maths Year 5", "en", "Year 5"))
        e.addSubject("Maths")
        val fr = e.addSkill("Fractions").id!!
        val halves = e.addSkill("Halves and quarters", fr).id!!
        val dec = e.addSkill("Decimals").id!!
        val geo = e.addSkill("Perimeter and area").id!!
        e.addPrerequisite(dec, halves)
        e.setDifficulties(dec, listOf(Difficulty.RECALL, Difficulty.APPLY))
        e.setAccepted(geo, false)
        if (withProblem) {
            val bad = e.draft.copy(
                skills = e.draft.skills.map { if (it.id == geo) it.copy(prerequisites = listOf("ghost")) else it },
                rejected = emptySet(),
            )
            return CurriculumEditor(bad, e.levelId)
        }
        return e
    }

    @Test fun homeNoCurriculum() = shoot("curriculum-home-none") {
        CurriculumHomeScreen(CurriculumUiState(profileName = "Léa", packs = listOf(example)), actions)
    }

    @Test fun homeWithUserPack() = shoot("curriculum-home-packs") {
        CurriculumHomeScreen(CurriculumUiState(profileName = "Léa", packs = listOf(example, mine), message = CurriculumMessage.Imported("tutor-maths")), actions)
    }

    @Test fun importError() = shoot("curriculum-import-error") {
        CurriculumHomeScreen(
            CurriculumUiState(
                profileName = "Léa", packs = listOf(example),
                importErrors = listOf("Skill 'a': missing prerequisite 'ghost'", "Prerequisite cycle: a -> b -> a", "Duplicate skill id 'b'", "Skill 'c': unknown subject 'x'"),
            ),
            actions,
        )
    }

    @Test fun parentOnly() = shoot("curriculum-parent-only") {
        CurriculumHomeScreen(CurriculumUiState(profileName = "Léa", isChild = true, packs = listOf(example), message = CurriculumMessage.ParentOnly), actions)
    }

    @Test fun indicativeExampleLabel() = shoot("curriculum-indicative-label", height = 420) {
        CurriculumHomeScreen(CurriculumUiState(profileName = "Léa", packs = listOf(example), approvedCount = 0), actions)
    }

    @Test fun propose() = shoot("curriculum-propose") {
        CurriculumProposeScreen(
            CurriculumUiState(
                stage = CurriculumStage.PROPOSE, defaultLevel = "5e", defaultLanguage = "en",
                proposalText = "Chapter 1. Fractions\nChapter 2. Decimals\nChapter 3. Perimeter and area",
                message = CurriculumMessage.Blocked(dev.pfongkye.ideas.learn.settings.LearnBlock.MODULE_ON_DEVICE_ONLY),
            ),
            actions,
        )
    }

    @Test fun reviewWithProblems() = shoot("curriculum-review-problems") {
        val e = draftEditor(withProblem = true)
        CurriculumReviewScreen(
            CurriculumUiState(stage = CurriculumStage.REVIEW, review = buildReviewUi(e, null)),
            CurriculumActions(review = CurriculumReviewActions()),
        )
    }

    @Test fun reviewValid() = shoot("curriculum-review") {
        val e = draftEditor(withProblem = false)
        CurriculumReviewScreen(CurriculumUiState(stage = CurriculumStage.REVIEW, review = buildReviewUi(e, null)), actions)
    }

    @Test fun reviewEditActions() = shoot("curriculum-review-edit", height = 1100) {
        val e = draftEditor(withProblem = false)
        val id = e.draft.skills.first { it.titles["en"] == "Decimals" }.id
        CurriculumReviewScreen(CurriculumUiState(stage = CurriculumStage.REVIEW, review = buildReviewUi(e, id)), actions)
    }

    @Test fun reviewCycleRefused() = shoot("curriculum-review-refused") {
        val e = draftEditor(withProblem = false)
        val dec = e.draft.skills.first { it.titles["en"] == "Decimals" }.id
        val halves = e.draft.skills.first { it.titles["en"] == "Halves and quarters" }.id
        val refused = e.addPrerequisite(halves, dec).error!!
        CurriculumReviewScreen(
            CurriculumUiState(stage = CurriculumStage.REVIEW, review = buildReviewUi(e, null), message = CurriculumMessage.Refused(refused)),
            actions,
        )
    }
}
