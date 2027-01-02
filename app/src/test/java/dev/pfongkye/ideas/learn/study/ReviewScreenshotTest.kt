package dev.pfongkye.ideas.learn.study

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.learn.engine.BreakReason
import dev.pfongkye.ideas.learn.engine.CalibrationNote
import dev.pfongkye.ideas.learn.engine.Confidence
import dev.pfongkye.ideas.learn.engine.DifficultyLevel
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnAvatar
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.srs.Rating
import dev.pfongkye.ideas.learn.ui.LearnHome
import dev.pfongkye.ideas.learn.ui.LearnProfileItem
import dev.pfongkye.ideas.ui.IdeasTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/** Renders the step 2 screens, in English and French, into docs/pr-screenshots/learn/step2-review. Skipped unless Gradle runs with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ReviewScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shoot(name: String, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h780dp")
            compose.setContent { IdeasTheme { Box(Modifier.size(360.dp, 780.dp)) { content() } } }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    private fun card(level: DifficultyLevel, options: List<String> = emptyList()) = ReviewCardUi(
        1, "What is 1/2 + 1/4?", "3/4", options, CardType.SHORT, level,
    )

    private val intervals = mapOf(
        Rating.Again to Duration.ofMinutes(1), Rating.Hard to Duration.ofMinutes(6),
        Rating.Good to Duration.ofDays(3), Rating.Easy to Duration.ofDays(9),
    )

    private fun review(ui: ReviewUi) = @Composable { ReviewScreen(ui.copy(totalXp = ui.totalXp.takeIf { it > 0 } ?: 120, streak = ui.streak.takeIf { it > 0 } ?: 3), StudyActions()) }

    @Test
    fun reviewPrompt() = shoot("review-prompt", review(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), total = 8, done = 2)))

    @Test
    fun confidenceRating() =
        shoot("review-confidence", review(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), confidence = Confidence.High, total = 8, done = 2)))

    @Test
    fun answerRevealed() = shoot(
        "review-answer",
        review(ReviewUi(stage = ReviewStage.ANSWER, card = card(DifficultyLevel.Recall), confidence = Confidence.Medium, intervals = intervals, total = 8, done = 2)),
    )

    @Test
    fun applyAttempt() = shoot(
        "review-apply-attempt",
        review(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Apply), attempt = "I add the numerators: 2/6?", total = 8, done = 3)),
    )

    @Test
    fun choiceCard() = shoot(
        "review-choice",
        review(ReviewUi(stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recognition, listOf("1/2", "3/4", "1", "2/6")), picked = 1, total = 8, done = 4)),
    )

    @Test
    fun calibrationNote() = shoot(
        "review-calibration-note",
        review(
            ReviewUi(
                stage = ReviewStage.ASKING, card = card(DifficultyLevel.Recall), total = 8, done = 3,
                feedback = ReviewFeedback(3, CalibrationNote.Overconfident),
            ),
        ),
    )

    @Test
    fun breakPrompt() = shoot("review-break", review(ReviewUi(stage = ReviewStage.BREAK, breakReason = BreakReason.SessionLength, total = 8, done = 8, sessionXp = 96)))

    @Test
    fun dailyLimitBreak() = shoot("review-break-daily", review(ReviewUi(stage = ReviewStage.BREAK, breakReason = BreakReason.DailyCap, total = 8, done = 8, sessionXp = 96)))

    @Test
    fun emptyState() = shoot("review-empty", review(ReviewUi(stage = ReviewStage.EMPTY, emptyReason = EmptyReason.NoCardsDue)))

    @Test
    fun skillList() = shoot(
        "skills",
        {
            SkillsScreen(
                StudyState(
                    screen = StudyScreen.SKILLS,
                    skills = listOf(
                        Skill(1, "p", null, "Fractions", "en", emptyList(), 2, false, true, 7),
                        Skill(2, "p", null, "Decimals", "en", emptyList(), 0, false, true, 3),
                        Skill(3, "p", null, "Percentages", "en", emptyList(), 4, true, true, 9),
                    ),
                ),
                StudyActions(),
            )
        },
    )

    @Test
    fun cardList() = shoot(
        "cards",
        {
            val skill = Skill(1, "p", null, "Fractions", "en", emptyList(), 2, false, true, 2)
            fun c(id: Long, q: String, a: String, status: CardReviewStatus = CardReviewStatus.ACCEPTED, level: DifficultyLevel = DifficultyLevel.Recall) =
                Card(id, "p", 1, null, CardType.SHORT, level, q, a, emptyList(), "", status, null, "en", false, 0)
            CardsScreen(
                StudyState(
                    screen = StudyScreen.CARDS, skills = listOf(skill), skillId = 1,
                    cards = listOf(c(1, "What is 1/2 + 1/4?", "3/4"), c(2, "Simplify 6/8", "3/4", level = DifficultyLevel.Apply), c(3, "Reduce 10/20", "1/2", CardReviewStatus.PENDING)),
                ),
                StudyActions(),
            )
        },
    )

    @Test
    fun cardForm() = shoot("card-form", { CardFormScreen(StudyState(screen = StudyScreen.CARD_FORM), StudyActions()) })

    private val ana = LearnProfileItem("a", "Ana", LearnAvatar.BLUE, LearnerKind.ADULT, "", ContentLanguage.EN)

    @Test
    fun homeWithDueCount() = shoot("home-due", { LearnHome(ana, dev.pfongkye.ideas.learn.ui.LearnActions(), StudySummary(dueCount = 12, totalXp = 340, streak = 5), StudyActions()) })

    @Test
    fun homeNothingDue() = shoot("home-nothing-due", { LearnHome(ana, dev.pfongkye.ideas.learn.ui.LearnActions(), StudySummary(dueCount = 0, totalXp = 0, streak = 0), StudyActions()) })
}
