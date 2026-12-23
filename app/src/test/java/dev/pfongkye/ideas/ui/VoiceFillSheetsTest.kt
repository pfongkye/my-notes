package dev.pfongkye.ideas.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.pdf.voice.ApplyReport
import dev.pfongkye.ideas.pdf.voice.DictationOnlyReason
import dev.pfongkye.ideas.pdf.voice.DictationState
import dev.pfongkye.ideas.pdf.voice.FillFailure
import dev.pfongkye.ideas.pdf.voice.FillPrompt
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.FillValidator
import dev.pfongkye.ideas.pdf.voice.NotPlaced
import dev.pfongkye.ideas.pdf.voice.ReviewAction
import dev.pfongkye.ideas.pdf.voice.ReviewState
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import dev.pfongkye.ideas.pdf.voice.VoiceFillState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Each state of the voice filling sheets, at 360 dp wide with a font scaled to 1.3. The state is given: no model, no microphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xxhdpi")
class VoiceFillSheetsTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private val actions = VoiceFillActions(
        onCancel = { calls += "cancel" },
        onInstallModel = { calls += "install" },
        onChooseProvider = { calls += "provider" },
        onAcceptDisclosure = { calls += "accept" },
        onDictate = { calls += "dictate" },
        onFill = { calls += "fill" },
        onAddStatement = { calls += "add" },
        onApply = { calls += "apply" },
        onApplyAll = { calls += "applyAll" },
        onUndo = { calls += "undo" },
    )

    private fun show(state: VoiceFillState, dictation: DictationState = DictationState.Idle, review: (ReviewAction) -> Unit = {}) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
            IdeasTheme { VoiceFillHost(state, dictation, VoiceFillActions(onReview = review, onCancel = actions.onCancel, onInstallModel = actions.onInstallModel,
                onChooseProvider = actions.onChooseProvider, onAcceptDisclosure = actions.onAcceptDisclosure, onDictate = actions.onDictate, onFill = actions.onFill,
                onAddStatement = actions.onAddStatement, onApply = actions.onApply, onApplyAll = actions.onApplyAll, onUndo = actions.onUndo)) }
        }
    }

    @Test
    fun noModelOffersToInstallOrChooseAndNothingIsSent() {
        show(VoiceFillState.Choose(FillPrompt.NeedsChoice))
        compose.onNodeWithText("Voice filling needs a model").assertIsDisplayed()
        compose.onNodeWithText("Install a model").performClick()
        compose.onNodeWithText("Choose a provider").performClick()
        assertEquals(listOf("install", "provider"), calls)
    }

    @Test
    fun theBlockedCloudOffersNoInstallAndNoProvider() {
        show(VoiceFillState.Choose(FillPrompt.PrivacyBlocked))
        compose.onNodeWithText("Close").assertIsDisplayed()
        compose.onNodeWithText("Install a model").assertDoesNotExist()
        compose.onNodeWithText("Choose a provider").assertDoesNotExist()
    }

    @Test
    fun theFirstCloudRunNamesTheProviderAndWhatLeavesThePhone() {
        show(VoiceFillState.Disclosure(Provider.GEMINI))
        compose.onNodeWithText("Send to Gemini?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("personal data", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Continue").performClick()
        assertEquals(listOf("accept"), calls)
    }

    @Test
    fun aScanSaysDictationOnlyAndOffersToDictate() {
        show(VoiceFillState.DictationOnly(DictationOnlyReason.SCANNED))
        compose.onNodeWithText("Dictation only").assertIsDisplayed()
        compose.onNodeWithText("Dictate").performClick()
        assertEquals(listOf("dictate"), calls)
    }

    @Test
    fun theRecordingSheetIsTheDictationSheet() {
        show(VoiceFillState.Listening(emptyList()), DictationState.Recording(3_000, 0.4f, 30_000))
        compose.onNodeWithText("0:03 of 0:30").assertIsDisplayed()
        compose.onNodeWithText("What goes in the form?").assertIsDisplayed()
    }

    @Test
    fun theProcessingStatesCanBeCancelled() {
        show(VoiceFillState.Filling(1, 3))
        compose.onNodeWithText("Filling the form: 1 of 3").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), calls)
    }

    private fun review(): ReviewState {
        val name = FillTarget("p1t1", 0, TargetKind.TEXT, "Nom")
        val sex = FillTarget("p1t2", 0, TargetKind.CHECK_GROUP, "Sexe", options = listOf(TargetOption("Garçon"), TargetOption("Fille")))
        val city = FillTarget("p2t1", 1, TargetKind.TEXT, "Ville")
        return ReviewState.of(
            listOf(
                FillValidator.Fill(name, "Martin", "nom Martin", FillValidator.Status.OK),
                FillValidator.Fill(sex, "Fille", "c'est une fille", FillValidator.Status.OK, 1),
                FillValidator.Fill(city, "Lyon", "à lyon", FillValidator.Status.NEEDS_CHECK),
            ),
        )
    }

    @Test
    fun theReviewShowsPagesQuotesAndTheFlagAndAppliesWhatIsAccepted() {
        val seen = mutableListOf<ReviewAction>()
        show(VoiceFillState.Review(review()), review = { seen += it })
        compose.onNodeWithText("Page 1").assertIsDisplayed()
        compose.onNodeWithText("You said: “nom Martin”").assertIsDisplayed()
        compose.onNodeWithText("Apply (2)").assertIsDisplayed()
        compose.onNodeWithText("Apply all").performClick()
        compose.onNodeWithText("Apply (2)").performClick()
        assertEquals(listOf("applyAll", "apply"), calls)
    }

    @Test
    fun theResultNamesTheTicksToPlaceAndTheValuesWithoutAPlace() {
        val report = ApplyReport(applied = 3, ticksSkipped = listOf("Sexe"), notPlaced = listOf(NotPlaced("Ville", "Lyon")), overlayItems = 2, tight = 1)
        show(VoiceFillState.Done(report))
        compose.onNodeWithText("3 values filled in.").assertIsDisplayed()
        compose.onNodeWithText("Sexe: box not detected: place the tick yourself.").assertIsDisplayed()
        compose.onNodeWithText("Undo all").performClick()
        assertEquals(listOf("undo"), calls)
    }

    @Test
    fun fieldEditsAreSaidToStayAfterUndo() {
        show(VoiceFillState.Done(ApplyReport(applied = 2, overlayItems = 1, fieldEdits = 1)))
        compose.onNodeWithText("Undo all does not take back the values written in form fields. Edit those fields by hand.").assertIsDisplayed()
    }

    @Test
    fun noFieldHintWithoutFieldEdits() {
        show(VoiceFillState.Done(ApplyReport(applied = 2, overlayItems = 2)))
        compose.onNodeWithText("Undo all does not take back the values written in form fields. Edit those fields by hand.").assertDoesNotExist()
    }

    @Test
    fun everyFailureHasAMessage() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        for (failure in FillFailure.entries) {
            assertEquals(failure.name, false, context.getString(fillFailureText(failure)).isBlank())
        }
    }

    @Test
    fun aFailureWithRetryOffersRetry() {
        show(VoiceFillState.Failed(FillFailure.PROVIDER, retry = true))
        compose.onNodeWithText("Retry").performClick()
        assertEquals(listOf("fill"), calls)
    }
}

/** The same messages in French, checked from the resources. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "fr-w360dp-h640dp-xxhdpi")
class VoiceFillFrenchTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun theFrenchStringsAreTheOnesTheBriefAsksFor() {
        assertEquals("Remplir en parlant", context.getString(dev.pfongkye.ideas.R.string.vf_entry))
        assertEquals("À vérifier", context.getString(dev.pfongkye.ideas.R.string.vf_review_check))
        assertEquals("Tout appliquer", context.getString(dev.pfongkye.ideas.R.string.vf_review_apply_all))
        assertEquals(
            "Sexe : case non détectée : placez la coche vous-même.",
            context.getString(dev.pfongkye.ideas.R.string.vf_done_tick_skipped, "Sexe"),
        )
    }

    @Test
    fun theEnglishToCheckAndTickMessagesExist() {
        val en = context.createConfigurationContext(android.content.res.Configuration().apply { setLocale(java.util.Locale.ENGLISH) })
        assertEquals("To check", en.getString(dev.pfongkye.ideas.R.string.vf_review_check))
        assertEquals("Sexe: box not detected: place the tick yourself.", en.getString(dev.pfongkye.ideas.R.string.vf_done_tick_skipped, "Sexe"))
    }
}
