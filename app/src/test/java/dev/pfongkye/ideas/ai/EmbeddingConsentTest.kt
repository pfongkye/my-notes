package dev.pfongkye.ideas.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The explicit choice before the first embedding run, the estimate it shows, and the recommended models. */
class EmbeddingConsentTest {
    private fun config(mode: ProcessingMode, provider: Provider = Provider.OPENAI, onlyDevice: Boolean = false) =
        FakeConfig(
            onDeviceOnly = onlyDevice,
            modes = mutableMapOf(Capability.EMBEDDINGS to mode),
            providers = mutableMapOf(Capability.EMBEDDINGS to provider),
        )

    private fun readiness(config: FakeConfig, confirmed: String?, installed: Boolean = true, keys: Set<Provider> = Provider.entries.toSet()) =
        EmbeddingConsent.readiness(config, confirmed, installed) { it in keys }

    @Test
    fun nothingStartsBeforeTheUserConfirmed() {
        for (mode in ProcessingMode.entries) {
            assertEquals(EmbeddingReadiness.NEEDS_CHOICE, readiness(config(mode), confirmed = null))
        }
    }

    @Test
    fun aConfirmedChoiceIsReadyWhenItsPrerequisitesHold() {
        val cloud = config(ProcessingMode.CLOUD)
        assertEquals(EmbeddingReadiness.READY, readiness(cloud, EmbeddingConsent.signature(cloud)))
        val device = config(ProcessingMode.ON_DEVICE)
        assertEquals(EmbeddingReadiness.READY, readiness(device, EmbeddingConsent.signature(device)))
    }

    @Test
    fun aConfirmedCloudChoiceStillNeedsAKeyAndTheSwitchOff() {
        val cloud = config(ProcessingMode.CLOUD)
        val signature = EmbeddingConsent.signature(cloud)
        assertEquals(EmbeddingReadiness.MISSING_KEY, readiness(cloud, signature, keys = emptySet()))
        cloud.onDeviceOnly = true
        assertEquals(EmbeddingReadiness.BLOCKED_BY_PRIVACY, readiness(cloud, signature))
    }

    @Test
    fun aConfirmedDeviceChoiceWithoutAModelIsMissingTheModel() {
        val device = config(ProcessingMode.ON_DEVICE)
        assertEquals(EmbeddingReadiness.MODEL_MISSING, readiness(device, EmbeddingConsent.signature(device), installed = false))
    }

    @Test
    fun changingTheModeTheProviderOrTheModelAsksAgain() {
        val cloud = config(ProcessingMode.CLOUD, Provider.OPENAI)
        val confirmed = EmbeddingConsent.signature(cloud)
        assertTrue(EmbeddingConsent.isConfirmed(cloud, confirmed))
        cloud.providers[Capability.EMBEDDINGS] = Provider.GEMINI
        assertFalse(EmbeddingConsent.isConfirmed(cloud, confirmed))
        cloud.providers[Capability.EMBEDDINGS] = Provider.OPENAI
        cloud.models[Capability.EMBEDDINGS to Provider.OPENAI] = "text-embedding-3-large"
        assertFalse(EmbeddingConsent.isConfirmed(cloud, confirmed))
        cloud.modes[Capability.EMBEDDINGS] = ProcessingMode.ON_DEVICE
        assertFalse(EmbeddingConsent.isConfirmed(cloud, confirmed))
        assertNotEquals(confirmed, EmbeddingConsent.signature(cloud))
    }

    @Test
    fun theSignatureNeverHoldsAKey() {
        assertFalse(EmbeddingConsent.signature(config(ProcessingMode.CLOUD)).contains(TEST_KEY))
    }

    @Test
    fun theEstimateCountsCardsCharactersAndTokens() {
        val estimate = EmbeddingEstimate.of(listOf(300, 600, 0), usdPerMillionTokens = 0.02)
        assertEquals(3, estimate.cards)
        assertEquals(900L, estimate.chars)
        assertEquals(300L, estimate.approxTokens)
        assertEquals(300 * 0.02 / 1_000_000, estimate.costUsd!!, 1e-12)
    }

    @Test
    fun theEstimateClipsLongTextsLikeTheClientsDo() {
        val estimate = EmbeddingEstimate.of(listOf(EmbeddingLimits.MAX_CHARS * 3), usdPerMillionTokens = null)
        assertEquals(EmbeddingLimits.MAX_CHARS.toLong(), estimate.chars)
        assertNull(estimate.costUsd)
    }

    @Test
    fun anEmptyLibraryCostsNothing() {
        val estimate = EmbeddingEstimate.of(emptyList(), 0.13)
        assertEquals(0, estimate.cards)
        assertEquals(0.0, estimate.costUsd!!, 0.0)
    }

    @Test
    fun everyProviderHasARecommendedMultilingualEmbeddingModelCheckedOnADate() {
        val recommended = CloudRecommended.parse(File("src/main/assets/models/cloud-recommended.json").readText())
        for (provider in Provider.entries) {
            assertTrue(ProviderSupport.supports(provider, Capability.EMBEDDINGS))
            val models = recommended.forStep(provider, Capability.EMBEDDINGS)
            assertTrue(provider.name, models.isNotEmpty())
            assertTrue(models.all { it.checked.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) })
            assertTrue(models.all { ModelKnowledge.warning(Capability.EMBEDDINGS, it.id) == null })
        }
        assertEquals(0.02, recommended.usdPerMillionTokens(Provider.OPENAI, Capability.EMBEDDINGS, "text-embedding-3-small")!!, 0.0)
        assertNull(recommended.usdPerMillionTokens(Provider.GEMINI, Capability.EMBEDDINGS, "gemini-embedding-2"))
        assertNull(recommended.usdPerMillionTokens(Provider.OPENAI, Capability.EMBEDDINGS, "unknown"))
    }

    @Test
    fun aChatModelIsWarnedAboutForTheStep() {
        assertEquals(ModelWarning.NOT_AN_EMBEDDING_MODEL, ModelKnowledge.warning(Capability.EMBEDDINGS, "gpt-5.4-mini"))
        assertNull(ModelKnowledge.warning(Capability.EMBEDDINGS, "openai/text-embedding-3-small"))
    }

    @Test
    fun embeddingsAreNotAStepOfACapture() {
        assertFalse(Capability.EMBEDDINGS in Capability.captureSteps)
        assertNotNull(Capability.EMBEDDINGS)
    }

    @Test
    fun theDeviceModelIsInTheCatalogueAsAnEmbeddingModelWithNoInventedHashOrSize() {
        val catalogue = dev.pfongkye.ideas.ai.ondevice.ModelCatalogue.parse(File("src/main/assets/models/catalogue.json").readText())
        val model = catalogue.models.single { it.task == dev.pfongkye.ideas.ai.ondevice.ModelTask.EMBEDDINGS }
        assertNull(model.sha256)
        assertNull(model.sizeBytes)
        assertNull(model.approxSizeBytes)
        assertEquals(null, dev.pfongkye.ideas.ai.ondevice.OnDeviceModelPolicy.pickModel(catalogue) { true }?.takeIf { it.task == dev.pfongkye.ideas.ai.ondevice.ModelTask.EMBEDDINGS })
    }
}
