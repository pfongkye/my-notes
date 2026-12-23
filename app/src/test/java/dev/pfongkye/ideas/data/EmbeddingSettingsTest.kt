package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingConsent
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.backup.SettingsAllowList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The embeddings step in the settings: defaults, the stored choice, and that nothing is sent by default. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EmbeddingSettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)

    @Test
    fun theStepDefaultsToTheDeviceWithMultilingualCloudModels() {
        val settings = Settings(context)
        assertEquals(ProcessingMode.ON_DEVICE, settings.mode(Capability.EMBEDDINGS))
        assertFalse(settings.hasChosenMode(Capability.EMBEDDINGS))
        assertEquals("gemini-embedding-2", settings.model(Capability.EMBEDDINGS, Provider.GEMINI))
        assertEquals("text-embedding-3-small", settings.model(Capability.EMBEDDINGS, Provider.OPENAI))
        assertEquals("openai/text-embedding-3-small", settings.model(Capability.EMBEDDINGS, Provider.OPENROUTER))
        // The other steps are as before.
        assertEquals(ProcessingMode.CLOUD, settings.mode(Capability.STRUCTURING))
    }

    @Test
    fun withoutAConfirmationNothingIsReadyWhateverTheMode() {
        val settings = Settings(context)
        assertNull(settings.embeddingConsent)
        assertEquals(EmbeddingReadiness.NEEDS_CHOICE, EmbeddingConsent.readiness(settings, settings.embeddingConsent, true) { true })
        settings.setMode(Capability.EMBEDDINGS, ProcessingMode.CLOUD)
        assertEquals(EmbeddingReadiness.NEEDS_CHOICE, EmbeddingConsent.readiness(settings, settings.embeddingConsent, true) { true })
    }

    @Test
    fun theConfirmationIsStoredAndLostWhenTheProviderChanges() {
        val settings = Settings(context)
        settings.setMode(Capability.EMBEDDINGS, ProcessingMode.CLOUD)
        settings.setProvider(Capability.EMBEDDINGS, Provider.OPENAI)
        settings.embeddingConsent = EmbeddingConsent.signature(settings)
        val again = Settings(context)
        assertEquals(EmbeddingReadiness.READY, EmbeddingConsent.readiness(again, again.embeddingConsent, false) { true })
        again.setProvider(Capability.EMBEDDINGS, Provider.GEMINI)
        assertEquals(EmbeddingReadiness.NEEDS_CHOICE, EmbeddingConsent.readiness(again, again.embeddingConsent, false) { true })
        again.embeddingConsent = null
        assertNull(Settings(context).embeddingConsent)
    }

    @Test
    fun theModeIsBackedUpButTheConfirmationIsNot() {
        assertTrue(SettingsAllowList.isAllowed("ai_mode_embeddings"))
        assertFalse(SettingsAllowList.isAllowed("embeddings_consent"))
        val settings = Settings(context)
        settings.embeddingConsent = "CLOUD|OPENAI|x"
        assertTrue(prefs.contains("embeddings_consent"))
    }
}
