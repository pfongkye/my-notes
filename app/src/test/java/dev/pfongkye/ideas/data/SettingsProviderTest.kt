package dev.pfongkye.ideas.data

import androidx.core.content.edit
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.Provider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Values stored by earlier versions keep working, and a value this version does not know falls back safely. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsProviderTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    @Test
    fun previousProviderAndModelValuesStillRead() {
        prefs.edit {
            putString("ai_provider_structuring", "OPENAI")
            putString("ai_provider_speech_to_text", "GEMINI")
            putString("ai_model_structuring_openai", "my-own-model")
        }
        val settings = Settings(context)
        assertEquals(Provider.OPENAI, settings.provider(Capability.STRUCTURING))
        assertEquals(Provider.GEMINI, settings.provider(Capability.SPEECH_TO_TEXT))
        assertEquals("my-own-model", settings.model(Capability.STRUCTURING, Provider.OPENAI))
    }

    @Test
    fun nothingStoredMeansGeminiAndTheOldDefaults() {
        val settings = Settings(context)
        assertEquals(Provider.GEMINI, settings.provider(Capability.IMAGE_READING))
        assertEquals("gemini-3.8-flash", settings.model(Capability.STRUCTURING, Provider.GEMINI))
        assertEquals("gpt-transcribe", settings.model(Capability.SPEECH_TO_TEXT, Provider.OPENAI))
        assertEquals("gpt-5.4-mini", settings.model(Capability.IMAGE_READING, Provider.OPENAI))
    }

    @Test
    fun unknownStoredProviderFallsBackToGemini() {
        prefs.edit { putString("ai_provider_structuring", "SOME_FUTURE_PROVIDER") }
        assertEquals(Provider.GEMINI, Settings(context).provider(Capability.STRUCTURING))
    }

    @Test
    fun openRouterIsStoredAndHasItsOwnModelPerStep() {
        val settings = Settings(context)
        settings.setProvider(Capability.IMAGE_READING, Provider.OPENROUTER)
        assertEquals(Provider.OPENROUTER, Settings(context).provider(Capability.IMAGE_READING))
        assertEquals("google/gemini-3.8-flash", settings.model(Capability.IMAGE_READING, Provider.OPENROUTER))
        assertEquals("openai/whisper-large-v3", settings.model(Capability.SPEECH_TO_TEXT, Provider.OPENROUTER))
        settings.setModel(Capability.IMAGE_READING, Provider.OPENROUTER, " anthropic/claude-sonnet-5.5 ")
        assertEquals("anthropic/claude-sonnet-5.5", Settings(context).model(Capability.IMAGE_READING, Provider.OPENROUTER))
        // Each provider keeps its own model for the step.
        assertEquals("gemini-3.8-flash", settings.model(Capability.IMAGE_READING, Provider.GEMINI))
    }

    @Test
    fun dataCollectionIsDeniedByDefault() {
        val settings = Settings(context)
        assertTrue(settings.openRouterDenyDataCollection)
        settings.openRouterDenyDataCollection = false
        assertFalse(Settings(context).openRouterDenyDataCollection)
    }

    @Test
    fun fromNameFallsBackForNullAndUnknown() {
        assertEquals(Provider.GEMINI, Provider.fromName(null))
        assertEquals(Provider.OPENROUTER, Provider.fromName("OPENROUTER"))
        assertEquals(Provider.OPENAI, Provider.fromName("bogus", Provider.OPENAI))
    }
}
