package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.profile.ParentGate
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestControllerTest {
    private val sources = InMemorySourceStore()
    private val cards = InMemoryDraftCardStore()
    private val gate = FakeGate()
    private val models = FakeModels()
    private var parentSays = false
    private val asked = mutableListOf<ParentAction>()
    private val parent = object : ParentGate {
        override suspend fun allow(action: ParentAction, profile: LearnerProfile): Boolean {
            asked += action
            return parentSays
        }
    }
    private var n = 0
    private fun controller(profile: LearnerProfile): IngestController {
        val service = IngestService(
            gate, { CloudAllowed.Yes }, models, AssetFilePromptLoader(), sources, cards, UrlFetcher(FakeHttp()),
            today = { "2027-01-01" }, newId = { "id${++n}" },
        )
        return IngestController(service, profile, cards, sources, parent, CoroutineScope(Dispatchers.Unconfined), costOf = { _, _ -> 0.0018 })
    }

    private fun reviewReady(c: IngestController) {
        models.answerer = ScriptedAnswerer(
            mutableListOf(
                """{"summary":"Plants and light."}""",
                cardsJson(card("Which pigment absorbs sunlight?"), card("Where is sugar stored?", "starch", passage = "P3", quote = "Glucose is stored as starch in the plant")),
            ),
        )
        c.submitText(ARTICLE)
        c.generate()
    }

    @Test
    fun theFlowGoesFromInputToPreviewToReview() {
        val c = controller(profile())
        models.answerer = ScriptedAnswerer(mutableListOf("""{"summary":"Plants and light."}"""))
        c.submitText(ARTICLE)
        val preview = c.state.value
        assertEquals(IngestStage.PREVIEW, preview.stage)
        assertEquals("Plants and light.", preview.preview!!.summary)
        assertTrue(preview.source!!.license.isUnknown)
        models.answerer = ScriptedAnswerer(mutableListOf(cardsJson(card("Which pigment absorbs sunlight?"))))
        c.generate()
        assertEquals(IngestStage.REVIEW, c.state.value.stage)
        assertEquals(1, c.state.value.drafts.size)
    }

    @Test
    fun acceptEditRejectAndAcceptAllChangeStatusOnly() {
        val c = controller(profile())
        reviewReady(c)
        val (first, second) = c.state.value.drafts
        c.startEdit(first.id)
        c.saveEdit(first.id, "Which pigment catches light?", "chlorophyll")
        assertEquals(DraftStatus.PENDING, c.state.value.drafts.first { it.id == first.id }.status)
        assertEquals("Which pigment catches light?", kotlinx.coroutines.runBlocking { cards.bySource("p1", first.sourceId) }.first { it.id == first.id }.prompt)
        c.reject(second.id)
        assertEquals(DraftStatus.REJECTED, c.state.value.drafts.first { it.id == second.id }.status)
        c.acceptAll()
        val byId = c.state.value.drafts.associateBy { it.id }
        assertEquals(DraftStatus.ACCEPTED, byId.getValue(first.id).status)
        assertEquals(DraftStatus.REJECTED, byId.getValue(second.id).status)
        assertTrue(asked.isEmpty())
        assertEquals(listOf(first.id), SessionEligibility.eligible(kotlinx.coroutines.runBlocking { cards.bySource("p1", first.sourceId) }).map { it.id })
    }

    @Test
    fun aChildNeedsTheParentToAccept() {
        val c = controller(profile(LearnerKind.CHILD))
        reviewReady(c)
        val id = c.state.value.drafts.first().id
        c.accept(id)
        assertEquals(IngestMessage.ParentNeeded, c.state.value.message)
        assertEquals(DraftStatus.PENDING, c.state.value.drafts.first { it.id == id }.status)
        assertEquals(listOf(ParentAction.ACCEPT_GENERATED_CARDS), asked)
        parentSays = true
        c.acceptAll()
        assertTrue(c.state.value.drafts.all { it.status == DraftStatus.ACCEPTED })
        assertNull(c.state.value.message)
    }

    @Test
    fun aChildCanRejectWithoutTheParent() {
        val c = controller(profile(LearnerKind.CHILD))
        reviewReady(c)
        c.reject(c.state.value.drafts.first().id)
        assertTrue(asked.isEmpty())
        assertEquals(DraftStatus.REJECTED, c.state.value.drafts.first().status)
    }

    @Test
    fun aChildSeesTheUrlBlockedMessage() {
        val c = controller(profile(LearnerKind.CHILD))
        assertTrue(c.state.value.childProfile)
        c.submitUrl("https://example.org/a")
        assertEquals(IngestMessage.Blocked(IngestBlock.CHILD_URL), c.state.value.message)
        assertEquals(IngestStage.ADD, c.state.value.stage)
        // A shared link goes the same way.
        c.submitText("https://example.org/a")
        assertEquals(IngestMessage.Blocked(IngestBlock.CHILD_URL), c.state.value.message)
    }

    @Test
    fun theFirstUseDialogCarriesTheCostAndResumesTheStep() {
        val c = controller(profile())
        gate.decision = LearnAiDecision.NeedsFirstUse(Provider.OPENROUTER, "some/model")
        c.submitText(ARTICLE)
        val dialog = c.state.value.firstUse!!
        assertEquals(0.0018, dialog.costUsd!!, 0.0)
        assertEquals("some/model", dialog.model)
        assertTrue(models.answerer.calls.isEmpty())
        gate.decision = LearnAiDecision.UseCloud(Provider.OPENROUTER, "some/model")
        models.answerer = ScriptedAnswerer(mutableListOf("""{"summary":"ok"}"""))
        c.confirmFirstUse()
        assertEquals(listOf(Provider.OPENROUTER), gate.acknowledged)
        assertNull(c.state.value.firstUse)
        assertEquals(IngestStage.PREVIEW, c.state.value.stage)
    }

    @Test
    fun aFailedGenerationKeepsNoCardAndCanBeRetried() {
        val c = controller(profile())
        models.answerer = ScriptedAnswerer(mutableListOf("""{"summary":"s"}""", "bad", "worse"))
        c.submitText(ARTICLE)
        c.generate()
        assertEquals(IngestMessage.Failed(IngestError.GENERATION_FAILED), c.state.value.message)
        assertEquals(SourceStatus.ERROR, c.state.value.source!!.status)
        assertTrue(c.state.value.drafts.isEmpty())
        models.answerer = ScriptedAnswerer(mutableListOf(cardsJson(card("Which pigment absorbs sunlight?"))))
        c.generate()
        assertEquals(IngestStage.REVIEW, c.state.value.stage)
        assertNotNull(c.state.value.drafts.singleOrNull())
    }

    @Test
    fun theUserConfirmsTheProposedLicence() {
        val http = FakeHttp()
        http.html("https://en.wikipedia.org/wiki/Photosynthesis", "<html lang=\"en\"><head><title>Photosynthesis</title></head><body><main><h1>Photosynthesis</h1><p>Plants make sugar from light and water.</p></main></body></html>")
        val service = IngestService(gate, { CloudAllowed.Yes }, models, AssetFilePromptLoader(), sources, cards, UrlFetcher(http), today = { "2027-01-01" }, newId = { "id${++n}" })
        val c = IngestController(service, profile(), cards, sources, parent, CoroutineScope(Dispatchers.Unconfined))
        models.answerer = ScriptedAnswerer(mutableListOf("""{"summary":"s"}"""))
        c.submitUrl("https://en.wikipedia.org/wiki/Photosynthesis")
        assertEquals(LicenseId.CC_BY_SA_4_0, c.state.value.proposal!!.license)
        assertTrue("never applied without the user", c.state.value.source!!.license.isUnknown)
        c.setLicense(LicenseId.CC_BY_SA_4_0)
        assertEquals("CC-BY-SA-4.0", c.state.value.source!!.license.licenseId)
        assertTrue(c.state.value.source!!.license.attribution.contains("Wikipedia contributors"))
    }
}
