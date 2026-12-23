package dev.pfongkye.ideas.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.pfongkye.ideas.pdf.voice.DictationFailure
import dev.pfongkye.ideas.pdf.voice.DictationState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The recording sheet in each state. The real recorder and transcriber are not involved: the state is given. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xxhdpi")
class DictationSheetTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun show(state: DictationState) = compose.setContent {
        IdeasTheme {
            DictationSheet(state, onStart = { calls += "start" }, onStop = { calls += "stop" }, onCancel = { calls += "cancel" })
        }
    }

    @Test
    fun idleStartsWithATapAndCancels() {
        show(DictationState.Idle)
        compose.onNodeWithText("Dictate").assertIsDisplayed()
        compose.onNodeWithContentDescription("Start recording").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("start", "cancel"), calls)
    }

    @Test
    fun recordingShowsTheTimerAndStopsWithATap() {
        show(DictationState.Recording(elapsedMs = 7_400, level = 0.4f, limitMs = 30_000))
        compose.onNodeWithText("0:07 of 0:30").assertIsDisplayed()
        compose.onNodeWithContentDescription("Microphone level").assertIsDisplayed()
        compose.onNodeWithContentDescription("Stop recording").performClick()
        assertEquals(listOf("stop"), calls)
    }

    @Test
    fun transcribingOffersCancel() {
        show(DictationState.Transcribing)
        compose.onNodeWithText("Transcribing…").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun aFailureShowsItsMessageWithRetryAndClose() {
        val state = androidx.compose.runtime.mutableStateOf<DictationState>(DictationState.Failed(DictationFailure.NOTHING_HEARD))
        compose.setContent { IdeasTheme { DictationSheet(state.value, { calls += "start" }, {}, { calls += "cancel" }) } }
        compose.onNodeWithText("No speech was heard. Try again, closer to the microphone.").assertIsDisplayed()
        compose.onNodeWithText("Try again").performClick()
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf("start", "cancel"), calls)
    }

    @Test
    fun everyFailureHasAMessageInEnglishAndFrench() {
        val base = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        for (locale in listOf(java.util.Locale.ENGLISH, java.util.Locale.FRENCH)) {
            val config = android.content.res.Configuration(base.resources.configuration).apply { setLocale(locale) }
            val context = base.createConfigurationContext(config)
            val texts = DictationFailure.entries.map { context.getString(dictationFailureText(it)) }
            assertEquals(locale.toString(), DictationFailure.entries.size, texts.toSet().size)
            texts.forEach { assert(it.isNotBlank()) }
        }
        val fr = android.content.res.Configuration(base.resources.configuration).apply { setLocale(java.util.Locale.FRENCH) }
        assertEquals("Dicter", base.createConfigurationContext(fr).getString(dev.pfongkye.ideas.R.string.pdf_tool_dictate))
    }

    @Test
    fun clockFormat() {
        assertEquals("0:00", dictationClock(0))
        assertEquals("0:09", dictationClock(9_999))
        assertEquals("0:30", dictationClock(30_000))
        assertEquals("1:05", dictationClock(65_000))
    }
}
