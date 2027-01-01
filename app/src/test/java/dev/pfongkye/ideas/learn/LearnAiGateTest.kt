package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnCostEstimate
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.learn.settings.PrivacyChange
import dev.pfongkye.ideas.learn.settings.StepChoice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnAiGateTest {
    private lateinit var fx: LearnFixture
    private var global = false
    private var keys = setOf(Provider.OPENROUTER)
    private lateinit var gate: LearnAiGate

    @Before
    fun setUp() {
        fx = LearnFixture()
        gate = LearnAiGate(fx.settings, { global }, { it in keys })
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun adult() = fx.profiles.create("Ana", LearnerKind.ADULT, "", ContentLanguage.EN)!!.id

    private fun blocked(reason: LearnBlock) = LearnAiDecision.Blocked(reason)

    @Test
    fun unknownProfileIsBlocked() = runBlocking {
        assertEquals(blocked(LearnBlock.NO_PROFILE), gate.decide("nobody", LearnStep.GRADING))
    }

    @Test
    fun adultFollowingTheAppSettingNeedsTheFirstUseDialogThenRuns() = runBlocking {
        val id = adult()
        val first = gate.decide(id, LearnStep.CARD_GENERATION)
        assertNotNull(first as? LearnAiDecision.NeedsFirstUse)
        first as LearnAiDecision.NeedsFirstUse
        assertEquals(Provider.OPENROUTER, first.provider)
        assertEquals(false, first.model.isBlank())
        gate.acknowledgeFirstUse(id, first.provider)
        assertEquals(LearnAiDecision.UseCloud(first.provider, first.model), gate.decide(id, LearnStep.CARD_GENERATION))
    }

    @Test
    fun theFirstUseDialogAppearsAgainWhenTheProviderChanges() = runBlocking {
        val id = adult()
        gate.acknowledgeFirstUse(id, Provider.OPENROUTER)
        assertNotNull(gate.decide(id, LearnStep.GRADING) as? LearnAiDecision.UseCloud)
        keys = keys + Provider.GEMINI
        fx.settings.setStep(id, LearnStep.GRADING, StepChoice(LearnProvider.GEMINI, "some-model"))
        assertNotNull(gate.decide(id, LearnStep.GRADING) as? LearnAiDecision.NeedsFirstUse)
    }

    @Test
    fun globalSwitchBlocksAFollowingProfile() = runBlocking {
        val id = adult()
        global = true
        assertEquals(blocked(LearnBlock.GLOBAL_SWITCH), gate.decide(id, LearnStep.GRADING))
    }

    @Test
    fun onDeviceOnlyBlocksCloudEvenWhenTheGlobalSwitchIsOff() = runBlocking {
        val id = adult()
        fx.settings.setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false, confirmed = false)
        assertEquals(blocked(LearnBlock.MODULE_ON_DEVICE_ONLY), gate.decide(id, LearnStep.GRADING))
    }

    @Test
    fun onDeviceStepsRunOnTheDeviceWhateverThePrivacyValue() = runBlocking {
        val id = adult()
        fx.settings.setStep(id, LearnStep.GRADING, StepChoice(LearnProvider.ON_DEVICE))
        global = true
        assertEquals(LearnAiDecision.UseDevice, gate.decide(id, LearnStep.GRADING))
        fx.settings.setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, true, false)
        assertEquals(LearnAiDecision.UseDevice, gate.decide(id, LearnStep.GRADING))
    }

    @Test
    fun allowCloudWithTheGlobalSwitchOnNeedsTheConfirmationDialog() = runBlocking {
        val id = adult()
        global = true
        // Without the dialog nothing is saved.
        assertEquals(PrivacyChange.NeedsConfirmation, fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, global, confirmed = false))
        assertEquals(ModulePrivacy.FOLLOW, fx.settings.load(id)!!.privacy)
        assertEquals(blocked(LearnBlock.GLOBAL_SWITCH), gate.decide(id, LearnStep.GRADING))
        // After the dialog is accepted Learn may reach the cloud although the global switch is on.
        assertEquals(PrivacyChange.Saved, fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, global, confirmed = true))
        assertNotNull(gate.decide(id, LearnStep.GRADING) as? LearnAiDecision.NeedsFirstUse)
        gate.acknowledgeFirstUse(id, Provider.OPENROUTER)
        assertNotNull(gate.decide(id, LearnStep.GRADING) as? LearnAiDecision.UseCloud)
    }

    @Test
    fun leavingAllowCloudClearsTheConfirmation() = runBlocking {
        val id = adult()
        global = true
        fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, global, confirmed = true)
        fx.settings.setPrivacy(id, ModulePrivacy.FOLLOW, global, confirmed = false)
        // Choosing Allow cloud again asks again.
        assertEquals(PrivacyChange.NeedsConfirmation, fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, global, confirmed = false))
    }

    @Test
    fun allowCloudWithTheGlobalSwitchOffNeedsNoDialogButAskingLaterStillRequiresIt() = runBlocking {
        val id = adult()
        assertEquals(PrivacyChange.Saved, fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = false, confirmed = false))
        gate.acknowledgeFirstUse(id, Provider.OPENROUTER)
        assertNotNull(gate.decide(id, LearnStep.GRADING) as? LearnAiDecision.UseCloud)
        // The user then turns the global switch on: the unconfirmed Allow cloud no longer passes.
        global = true
        assertEquals(blocked(LearnBlock.NEEDS_CONFIRMATION), gate.decide(id, LearnStep.GRADING))
    }

    @Test
    fun embeddingsAreOffByDefault() = runBlocking {
        val id = adult()
        assertEquals(blocked(LearnBlock.STEP_OFF), gate.decide(id, LearnStep.EMBEDDINGS))
    }

    @Test
    fun aMissingKeyOrModelBlocksBeforeTheFirstUseDialog() = runBlocking {
        val id = adult()
        keys = emptySet()
        assertEquals(blocked(LearnBlock.MISSING_KEY), gate.decide(id, LearnStep.GRADING))
        keys = setOf(Provider.OPENAI)
        fx.settings.setStep(id, LearnStep.GRADING, StepChoice(LearnProvider.OPENAI, ""))
        assertEquals(blocked(LearnBlock.MISSING_MODEL), gate.decide(id, LearnStep.GRADING))
    }

    @Test
    fun aChildProfileStaysOnTheDeviceAndCannotUseCloudUntilItChangesBothSettings() = runBlocking {
        val id = fx.profiles.create("Léo", LearnerKind.CHILD, "", ContentLanguage.FR)!!.id
        assertEquals(LearnAiDecision.UseDevice, gate.decide(id, LearnStep.CARD_GENERATION))
        fx.settings.setStep(id, LearnStep.CARD_GENERATION, StepChoice(LearnProvider.OPENROUTER, "x"))
        assertEquals(blocked(LearnBlock.MODULE_ON_DEVICE_ONLY), gate.decide(id, LearnStep.CARD_GENERATION))
    }

    @Test
    fun costEstimateUsesTheSampleDocument() {
        // docs/learn.md section 14: qwen/qwen3.7-flash at 0.03 / 0.13 per million tokens costs about $0.0018 for the sample.
        val cost = LearnCostEstimate.forSampleDocument(0.03 / 1e6, 0.13 / 1e6)!!
        assertEquals(0.00179, cost, 0.00001)
        assertNull(LearnCostEstimate.forSampleDocument(null, 0.1))
        assertNull(LearnCostEstimate.forSampleDocument(0.1, null))
    }
}
