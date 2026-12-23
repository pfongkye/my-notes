package dev.pfongkye.ideas.data

import androidx.core.content.edit
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The voice filling step: its defaults, and that adding it changed nothing for the other steps. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FormFillingSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    @Test
    fun newStepDefaultsToTheDeviceAndIsNotChosen() {
        val settings = Settings(context)
        assertEquals(ProcessingMode.ON_DEVICE, settings.mode(Capability.FORM_FILLING))
        assertFalse(settings.hasChosenMode(Capability.FORM_FILLING))
        assertEquals(Provider.GEMINI, settings.provider(Capability.FORM_FILLING))
        assertEquals("gemini-3.8-flash", settings.model(Capability.FORM_FILLING, Provider.GEMINI))
        assertEquals("gpt-5.4-mini", settings.model(Capability.FORM_FILLING, Provider.OPENAI))
        assertEquals("google/gemini-3.8-flash", settings.model(Capability.FORM_FILLING, Provider.OPENROUTER))
    }

    @Test
    fun readingTheDefaultsWritesNothing() {
        val before = prefs.all.toMap()
        val settings = Settings(context)
        Capability.entries.forEach { c -> settings.mode(c); Provider.entries.forEach { settings.model(c, it) } }
        assertEquals(before, prefs.all.toMap())
    }

    @Test
    fun existingInstallsKeepEveryOtherStepAsItWas() {
        // An install from before the step: STRUCTURING on the device, nothing stored for the others.
        prefs.edit {
            putString("ai_mode_structuring", "ON_DEVICE")
            putString("ai_provider_image_reading", "OPENAI")
            putString("ai_model_structuring_openai", "my-own-model")
        }
        val settings = Settings(context)
        assertEquals(ProcessingMode.ON_DEVICE, settings.mode(Capability.STRUCTURING))
        assertEquals(ProcessingMode.CLOUD, settings.mode(Capability.SPEECH_TO_TEXT))
        assertEquals(ProcessingMode.CLOUD, settings.mode(Capability.IMAGE_READING))
        assertEquals(Provider.OPENAI, settings.provider(Capability.IMAGE_READING))
        assertEquals("my-own-model", settings.model(Capability.STRUCTURING, Provider.OPENAI))
        // The new step does not follow the structuring step.
        assertEquals(ProcessingMode.ON_DEVICE, settings.mode(Capability.FORM_FILLING))
        assertFalse(settings.hasChosenMode(Capability.FORM_FILLING))
        assertEquals(Provider.GEMINI, settings.provider(Capability.FORM_FILLING))
    }

    @Test
    fun anExplicitChoiceIsRememberedForThisStepOnly() {
        val settings = Settings(context)
        settings.setMode(Capability.FORM_FILLING, ProcessingMode.CLOUD)
        settings.setProvider(Capability.FORM_FILLING, Provider.OPENROUTER)
        settings.setModel(Capability.FORM_FILLING, Provider.OPENROUTER, "anthropic/claude-sonnet-5.5")
        val again = Settings(context)
        assertTrue(again.hasChosenMode(Capability.FORM_FILLING))
        assertEquals(ProcessingMode.CLOUD, again.mode(Capability.FORM_FILLING))
        assertEquals("anthropic/claude-sonnet-5.5", again.model(Capability.FORM_FILLING, Provider.OPENROUTER))
        assertFalse(again.hasChosenMode(Capability.STRUCTURING))
        assertEquals(Provider.GEMINI, again.provider(Capability.STRUCTURING))
        // Choosing on the device explicitly counts as a choice too.
        settings.setMode(Capability.FORM_FILLING, ProcessingMode.ON_DEVICE)
        assertTrue(Settings(context).hasChosenMode(Capability.FORM_FILLING))
    }
}
