package dev.pfongkye.ideas.expenses.search

import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.EmbeddingConsent
import dev.pfongkye.ideas.ai.FakeConfig
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.embedding.RunOutcome
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The consent gate as the app wires it: the same chain `AppContainer.embeddingJob` runs, with a fake cloud client. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExpenseSearchConsentTest {
    private val f = ExpenseSearchFixture()
    private val cloudClient = ConceptEmbedder()
    private val model = "openai|m1"
    private val config = FakeConfig(
        modes = mutableMapOf(Capability.EMBEDDINGS to ProcessingMode.CLOUD),
        providers = mutableMapOf(Capability.EMBEDDINGS to Provider.OPENAI),
    )
    private var stored: String? = null

    @After
    fun tearDown() = f.close()

    private fun chain() = ExpenseSearchConsent.jobPass(f.db, config) { stored }

    @Test
    fun withoutTheConsent_noExpenseTextReachesTheCloudClient() = runBlocking {
        f.expense("Starbucks")
        f.draft("CB CARREFOUR")
        assertEquals(RunOutcome.Done(0), chain().run(model, cloudClient))
        assertEquals(0, cloudClient.batches)
        assertTrue(cloudClient.texts.isEmpty())
    }

    @Test
    fun withTheConsentForThisProviderAndModel_expensesAreSent() = runBlocking {
        f.expense("Starbucks")
        stored = EmbeddingConsent.signature(config)
        assertEquals(RunOutcome.Done(1), chain().run(model, cloudClient))
        assertEquals(listOf("Starbucks"), cloudClient.texts)
    }

    @Test
    fun aConsentForAnotherProviderOrModel_isStale_andNothingIsSent() = runBlocking {
        f.expense("Starbucks")
        stored = EmbeddingConsent.signature(config)
        config.providers[Capability.EMBEDDINGS] = Provider.GEMINI
        assertEquals(RunOutcome.Done(0), chain().run(model, cloudClient))
        config.providers[Capability.EMBEDDINGS] = Provider.OPENAI
        config.models[Capability.EMBEDDINGS to Provider.OPENAI] = "other-model"
        assertEquals(RunOutcome.Done(0), chain().run(model, cloudClient))
        assertEquals(0, cloudClient.batches)
    }

    @Test
    fun aRunAfterRevoke_sendsNothing() = runBlocking {
        f.expense("Starbucks")
        stored = EmbeddingConsent.signature(config)
        stored = null
        assertEquals(RunOutcome.Done(0), chain().run(model, cloudClient))
        assertEquals(0, cloudClient.batches)
    }

    @Test
    fun revokingDuringARun_stopsBeforeTheNextBatch() = runBlocking {
        repeat(5) { f.expense("Starbucks $it") }
        stored = EmbeddingConsent.signature(config)
        cloudClient.onBatch = { stored = null }
        val gated = GatedEmbeddingPass({ ExpenseSearchConsent.allowed(config, stored) }, ExpenseEmbeddingRunner(f.db, batchSize = 2))
        val outcome = gated.run(model, cloudClient)
        assertTrue(outcome is RunOutcome.Paused)
        assertEquals(1, cloudClient.batches)
    }

    @Test
    fun onDevice_noConsentIsNeeded() = runBlocking {
        config.modes[Capability.EMBEDDINGS] = ProcessingMode.ON_DEVICE
        f.expense("Starbucks")
        assertEquals(RunOutcome.Done(1), chain().run("device|m1", cloudClient))
    }
}
