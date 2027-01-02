package dev.pfongkye.ideas.learn.ingest

import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.curriculum.Difficulty
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnStep
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IngestPipelineTest {
    private val sources = InMemorySourceStore()
    private val cards = InMemoryDraftCardStore()
    private val gate = FakeGate()
    private val models = FakeModels()
    private val http = FakeHttp()
    private var ids = 0
    private var privacy: CloudAllowed = CloudAllowed.Yes
    private val service = IngestService(
        gate, { privacy }, models, AssetFilePromptLoader(), sources, cards, UrlFetcher(http),
        today = { "2027-01-01" }, now = { 5L }, newId = { "id${++ids}" },
    )
    private val ana = profile()

    private fun replies(vararg r: String) {
        models.answerer = ScriptedAnswerer(r.toMutableList())
    }

    private fun source() = runBlocking {
        val doc = (service.importText(ARTICLE, "Photosynthesis") as Step.Done).value
        service.createSource(ana, doc)
    }

    private fun generate(id: String) = runBlocking { service.generate(ana, id) }

    @Test
    fun aValidReplyGivesPendingCardsWithCitations() {
        val s = source()
        replies(cardsJson(card("Which pigment absorbs sunlight?")))
        val result = (generate(s.id) as Step.Done).value
        assertEquals(1, result.cards.size)
        val c = result.cards.single()
        assertEquals(DraftStatus.PENDING, c.status)
        assertEquals("p1", c.citation.passageId)
        assertEquals(Difficulty.RECALL, c.level)
        assertEquals(SourceStatus.READY, runBlocking { sources.get(ana.id, s.id) }!!.status)
        assertEquals(1, runBlocking { cards.bySource(ana.id, s.id) }.size)
    }

    @Test
    fun aCardWithAnInventedFactIsDroppedAndCounted() {
        val s = source()
        replies(
            cardsJson(
                card("Which pigment absorbs sunlight?"),
                card("Who discovered it?", "Priestley", quote = "Joseph Priestley discovered it in 1774"),
                card("Where is sugar stored?", "starch", passage = "P9", quote = "Glucose is stored as starch in the plant"),
            ),
        )
        val result = (generate(s.id) as Step.Done).value
        assertEquals(1, result.cards.size)
        assertEquals(2, result.stats.droppedNoCitation)
        assertEquals(2, runBlocking { sources.get(ana.id, s.id) }!!.stats.dropped)
    }

    @Test
    fun aQuoteMatchesAfterNormalisation() {
        val s = source()
        replies(cardsJson(card("Which pigment absorbs sunlight?", quote = "the GREEN pigment  chlorophyll absorbs sunlight.")))
        assertEquals(1, (generate(s.id) as Step.Done).value.cards.size)
    }

    @Test
    fun invalidJsonIsRepairedOnceWithASecondCall() {
        val s = source()
        replies("Sure! here are cards: {cards: oops", cardsJson(card("Which pigment absorbs sunlight?")))
        assertEquals(1, (generate(s.id) as Step.Done).value.cards.size)
        assertEquals(2, models.answerer.calls.size)
        assertTrue(models.answerer.calls[1].second.contains("Sure! here are cards"))
    }

    @Test
    fun aSecondInvalidReplyFailsTheRunAndCreatesNoCard() {
        val s = source()
        replies("nope", "still nope")
        val step = generate(s.id)
        assertEquals(IngestError.GENERATION_FAILED, (step as Step.Failed).error)
        val stored = runBlocking { sources.get(ana.id, s.id) }!!
        assertEquals(SourceStatus.ERROR, stored.status)
        assertTrue(stored.error!!.isNotBlank())
        assertTrue(runBlocking { cards.bySource(ana.id, s.id) }.isEmpty())
        // The retry works on the same source.
        replies(cardsJson(card("Which pigment absorbs sunlight?")))
        assertTrue(generate(s.id) is Step.Done)
        assertEquals(SourceStatus.READY, runBlocking { sources.get(ana.id, s.id) }!!.status)
    }

    @Test
    fun duplicatesOfExistingCardsAreDropped() {
        runBlocking {
            cards.insertAll(listOf(DraftCard("old", ana.id, "other", DraftType.SHORT_ANSWER, Difficulty.RECALL, "Which pigment absorbs sunlight", "x", citation = Citation("p1", "q"), status = DraftStatus.ACCEPTED)))
        }
        val s = source()
        replies(cardsJson(card("Which  pigment absorbs sunlight?"), card("Which pigment absorbs sunlight???"), card("What is stored as starch?", "glucose", passage = "P3", quote = "Glucose is stored as starch in the plant")))
        val result = (generate(s.id) as Step.Done).value
        assertEquals(1, result.cards.size)
        assertEquals(2, result.stats.droppedDuplicate)
    }

    @Test
    fun badShapesAreDropped() {
        val s = source()
        replies(
            cardsJson(
                card("No blank here", type = "cloze"),
                card("Pick one", type = "multiple_choice", distractors = """["only one"]"""),
                card("The pigment is [...] and absorbs sunlight", type = "cloze"),
                card("Pick the pigment", "chlorophyll", type = "multiple_choice", level = "recognition", distractors = """["carotene","melanin","keratin"]"""),
            ),
        )
        val result = (generate(s.id) as Step.Done).value
        assertEquals(2, result.cards.size)
        assertEquals(2, result.stats.droppedInvalid)
        val mc = result.cards.single { it.type == DraftType.MULTIPLE_CHOICE }
        assertEquals(listOf("chlorophyll", "carotene", "melanin", "keratin"), mc.choices)
        assertEquals(Difficulty.RECOGNITION, mc.level)
    }

    @Test
    fun pendingCardsStayOutOfSessions() {
        val s = source()
        replies(cardsJson(card("Which pigment absorbs sunlight?")))
        val c = (generate(s.id) as Step.Done).value.cards
        assertTrue(SessionEligibility.eligible(c).isEmpty())
        assertTrue(SessionEligibility.eligible(c.map { it.copy(status = DraftStatus.ACCEPTED) }).size == 1)
        assertTrue(SessionEligibility.eligible(c.map { it.copy(status = DraftStatus.REJECTED) }).isEmpty())
    }

    @Test
    fun theLicenceIsUnknownUntilTheUserConfirms() {
        val s = source()
        assertTrue(s.license.isUnknown)
        assertFalse(ExportPolicy.canExport(s))
        val confirmed = runBlocking { service.setLicense(ana, s.id, LicenseId.CC_BY_SA_4_0) }!!
        assertTrue(ExportPolicy.canExport(confirmed))
        assertTrue(confirmed.license.shareAlike)
    }

    @Test
    fun theGateIsAskedForEveryModelStep() {
        val s = source()
        replies("""{"summary":"About plants."}""")
        val preview = (runBlocking { service.preview(ana, s.id) } as Step.Done).value
        assertEquals("About plants.", preview.summary)
        assertEquals(listOf("Photosynthesis", "Inputs", "Outputs"), preview.outline.map { it.title })
        replies(cardsJson())
        generate(s.id)
        assertEquals(listOf(LearnStep.CARD_GENERATION, LearnStep.CARD_GENERATION), gate.asked)
        assertTrue(cards.let { runBlocking { it.pending(ana.id) } }.isEmpty())
    }

    @Test
    fun aBlockedStepSendsNothing() {
        val s = source()
        replies(cardsJson(card("x?")))
        gate.decision = LearnAiDecision.Blocked(LearnBlock.MODULE_ON_DEVICE_ONLY)
        assertEquals(Step.Blocked(IngestBlock.MODULE_ON_DEVICE_ONLY), generate(s.id))
        assertTrue(models.answerer.calls.isEmpty())
        // The preview still shows the headings, without a summary.
        val preview = (runBlocking { service.preview(ana, s.id) } as Step.Done).value
        assertNull(preview.summary)
        assertEquals(IngestBlock.MODULE_ON_DEVICE_ONLY, preview.summaryBlocked)
        assertEquals(3, preview.outline.size)
    }

    @Test
    fun firstCloudUseAsksBeforeAnythingIsSent() {
        val s = source()
        gate.decision = LearnAiDecision.NeedsFirstUse(Provider.OPENROUTER, "some/model")
        val step = generate(s.id)
        assertEquals(Step.NeedsFirstUse(LearnStep.CARD_GENERATION, Provider.OPENROUTER, "some/model"), step)
        assertTrue(models.answerer.calls.isEmpty())
        runBlocking { service.acknowledgeFirstUse(ana, Provider.OPENROUTER) }
        assertEquals(listOf(Provider.OPENROUTER), gate.acknowledged)
        gate.decision = LearnAiDecision.UseCloud(Provider.OPENROUTER, "some/model")
        replies(cardsJson(card("Which pigment absorbs sunlight?")))
        assertTrue(generate(s.id) is Step.Done)
    }

    @Test
    fun aChildProfileCannotImportAUrl() {
        val step = runBlocking { service.importUrl(profile(LearnerKind.CHILD), "https://example.org/a") }
        assertEquals(Step.Blocked(IngestBlock.CHILD_URL), step)
        assertTrue(http.requested.isEmpty())
    }

    @Test
    fun thePrivacyValueBlocksUrlImport() {
        privacy = CloudAllowed.No(CloudBlockReason.GLOBAL_SWITCH)
        assertEquals(Step.Blocked(IngestBlock.PRIVACY_URL), runBlocking { service.importUrl(ana, "https://example.org/a") })
        assertTrue(http.requested.isEmpty())
        privacy = CloudAllowed.Yes
        http.html("https://example.org/a", "<html><body><main><h1>Hi</h1><p>Some text here.</p></main></body></html>")
        assertTrue(runBlocking { service.importUrl(ana, "https://example.org/a") } is Step.Done)
    }

    @Test
    fun scannedPdfPagesNeedTheDocumentReadingStep() {
        val pages = object : PdfPages {
            override val pageCount = 2
            override suspend fun text(page: Int) = if (page == 0) "A page with a real text layer that is long enough to count as text." else ""
            override suspend fun renderJpeg(page: Int) = java.io.File.createTempFile("page", ".jpg")
        }
        gate.decision = LearnAiDecision.Blocked(LearnBlock.GLOBAL_SWITCH)
        // Some text exists, so the PDF is still usable without the reader.
        val partial = runBlocking { service.importPdf(ana, "a.pdf", pages) } as Step.Done
        assertEquals(1, partial.value.pagesRead)
        assertEquals(0, models.reader.reads)
        gate.decision = LearnAiDecision.UseDevice
        val full = runBlocking { service.importPdf(ana, "a.pdf", pages) } as Step.Done
        assertEquals(2, full.value.pagesRead)
        assertEquals(1, models.reader.reads)
        assertEquals(listOf(LearnStep.DOCUMENT_READING, LearnStep.DOCUMENT_READING), gate.asked)
    }

    @Test
    fun aPdfWithNoTextAndABlockedReaderIsBlocked() {
        val pages = object : PdfPages {
            override val pageCount = 1
            override suspend fun text(page: Int) = ""
            override suspend fun renderJpeg(page: Int) = java.io.File.createTempFile("page", ".jpg")
        }
        gate.decision = LearnAiDecision.Blocked(LearnBlock.MISSING_KEY)
        assertEquals(Step.Blocked(IngestBlock.MISSING_KEY), runBlocking { service.importPdf(ana, "a.pdf", pages) })
    }

    @Test
    fun mdnCardsNeverCarryCode() {
        val mdn = "https://developer.mozilla.org/en-US/docs/Web/API/Foo"
        http.html(
            mdn,
            "<html><body><main><h1>Foo</h1><p>The Foo interface represents a thing that can be used by scripts.</p>" +
                "<pre>const foo = new Foo(); foo.run();</pre></main></body></html>",
        )
        val doc = (runBlocking { service.importUrl(ana, mdn) } as Step.Done).value
        assertFalse(doc.text.contains("new Foo()"))
        val s = runBlocking { service.createSource(ana, doc) }
        replies(
            cardsJson(
                card("What does Foo represent?", "a thing", passage = "P1", quote = "The Foo interface represents a thing"),
                card("Show code", "```js\\nfoo.run()\\n```", passage = "P1", quote = "The Foo interface represents a thing"),
            ),
        )
        val result = (generate(s.id) as Step.Done).value
        assertEquals(1, result.cards.size)
        assertEquals(1, result.stats.droppedInvalid)
    }
}
