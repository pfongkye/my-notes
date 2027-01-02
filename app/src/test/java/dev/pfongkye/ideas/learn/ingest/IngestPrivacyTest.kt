package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.learn.LearnFixture
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnPrivacy
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.learn.settings.StepChoice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The real `LearnAiGate` and `LearnPrivacy` behind the ingestion service: the module privacy value applies. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IngestPrivacyTest {
    private lateinit var fx: LearnFixture
    private var global = false
    private val models = FakeModels()
    private lateinit var service: IngestService

    @Before
    fun setUp() {
        fx = LearnFixture()
        val gate = LearnAiGate(fx.settings, { global }, { true })
        service = IngestService(
            LearnIngestGate(gate),
            { id -> fx.settings.load(id)!!.let { LearnPrivacy.resolve(it.privacy, global, it.cloudConfirmed) } },
            models, AssetFilePromptLoader(), InMemorySourceStore(), InMemoryDraftCardStore(),
            UrlFetcher(FakeHttp()), today = { "2027-01-01" },
        )
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun adult() = fx.profiles.create("Ana", LearnerKind.ADULT, "", ContentLanguage.EN)!!

    private suspend fun generate(profile: dev.pfongkye.ideas.learn.profile.LearnerProfile): Step<GenerationResult> {
        val doc = (service.importText(ARTICLE, "Photosynthesis") as Step.Done).value
        val source = service.createSource(profile, doc)
        models.answerer = ScriptedAnswerer(mutableListOf(cardsJson(card("Which pigment absorbs sunlight?"))))
        return service.generate(profile, source.id)
    }

    @Test
    fun followingTheAppSettingBlocksTheCloudWhileTheGlobalSwitchIsOn() = runBlocking {
        val ana = adult()
        global = true
        assertEquals(Step.Blocked(IngestBlock.GLOBAL_SWITCH), generate(ana))
        assertTrue(models.answerer.calls.isEmpty())
    }

    @Test
    fun allowCloudNeedsConfirmationThenRunsAfterTheFirstUseDialog() = runBlocking {
        val ana = adult()
        global = true
        fx.settings.setPrivacy(ana.id, ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = false, confirmed = false)
        assertEquals(Step.Blocked(IngestBlock.NEEDS_CONFIRMATION), generate(ana))
        fx.settings.setPrivacy(ana.id, ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = true, confirmed = true)
        val first = generate(ana)
        assertTrue(first is Step.NeedsFirstUse)
        assertTrue(models.answerer.calls.isEmpty())
        service.acknowledgeFirstUse(ana, (first as Step.NeedsFirstUse).provider)
        assertTrue(generate(ana) is Step.Done)
        assertEquals(1, models.answerer.calls.size)
    }

    @Test
    fun onDeviceOnlyBeatsTheGlobalSwitchOffAndBlocksTheCloud() = runBlocking {
        val ana = adult()
        fx.settings.setPrivacy(ana.id, ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false, confirmed = false)
        assertEquals(Step.Blocked(IngestBlock.MODULE_ON_DEVICE_ONLY), generate(ana))
        // The same profile can still use a device model.
        fx.settings.setStep(ana.id, LearnStep.CARD_GENERATION, StepChoice(LearnProvider.ON_DEVICE))
        assertTrue(generate(ana) is Step.Done)
    }

    @Test
    fun aChildProfileRunsOnTheDeviceAndCannotFetchAUrl() = runBlocking {
        val camille = fx.profiles.create("Camille", LearnerKind.CHILD, "CM2", ContentLanguage.FR)!!
        assertTrue(generate(camille) is Step.Done)
        assertEquals(Step.Blocked(IngestBlock.CHILD_URL), service.importUrl(camille, "https://example.org/a"))
        // An adult on an allowed module may fetch.
        val ana = adult()
        assertEquals(CloudAllowed.Yes, LearnPrivacy.resolve(fx.settings.load(ana.id)!!.privacy, global, false))
        assertTrue(service.importUrl(ana, "https://example.org/a") !is Step.Blocked)
        global = true
        assertEquals(Step.Blocked(IngestBlock.PRIVACY_URL), service.importUrl(ana, "https://example.org/a"))
    }
}
