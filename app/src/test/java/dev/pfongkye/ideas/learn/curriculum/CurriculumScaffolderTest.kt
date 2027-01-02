package dev.pfongkye.ideas.learn.curriculum

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.LearnFixture
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnProvider
import dev.pfongkye.ideas.learn.settings.LearnStep
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import dev.pfongkye.ideas.learn.settings.StepChoice
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CurriculumScaffolderTest {
    private lateinit var fx: LearnFixture
    private var global = false
    private lateinit var gate: LearnAiGate
    private val calls = mutableListOf<Triple<LearnAiDecision, String, String>>()
    private val replies = ArrayDeque<() -> String>()
    private lateinit var scaffolder: CurriculumScaffolder

    private val good = """{"subjects":[{"id":"m","title":"Maths"}],"skills":[
        {"id":"s1","subject":"m","parent":null,"title":"Fractions","prerequisites":[],"difficulty":["recall"]},
        {"id":"s2","subject":"m","parent":"s1","title":"Halves","prerequisites":[],"difficulty":[]},
        {"id":"s3","subject":"m","parent":null,"title":"Decimals","prerequisites":["s2"],"difficulty":["apply","transfer"]}]}"""
    private val missingPrereq = """{"subjects":[{"id":"m","title":"Maths"}],"skills":[
        {"id":"s1","subject":"m","parent":null,"title":"Fractions","prerequisites":["s9"]}]}"""
    private val cyclic = """{"subjects":[{"id":"m","title":"M"}],"skills":[
        {"id":"s1","subject":"m","title":"A","prerequisites":["s2"]},{"id":"s2","subject":"m","title":"B","prerequisites":["s1"]}]}"""

    private val request = ScaffoldRequest("Chapter 1: Fractions\nChapter 2: Decimals", "Year 5", "Maths", "en")

    @Before
    fun setUp() {
        fx = LearnFixture()
        gate = LearnAiGate(fx.settings, { global }, { true })
        scaffolder = CurriculumScaffolder(
            gate,
            { decision, system, user ->
                calls += Triple(decision, system, user)
                (replies.removeFirstOrNull() ?: { good })()
            },
            CurriculumTestSupport.prompts,
        )
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun profile(name: String = "Ana", kind: LearnerKind = LearnerKind.ADULT) =
        fx.profiles.create(name, kind, "", ContentLanguage.EN)!!.id

    /** A profile whose Tree scaffolding step runs on the device, so no first-use dialog is in the way. */
    private suspend fun deviceProfile(): String {
        val id = profile()
        fx.settings.setStep(id, LearnStep.TREE_SCAFFOLDING, StepChoice(LearnProvider.ON_DEVICE))
        return id
    }

    @Test fun `valid output gives a draft with the document structure and nothing is created`() = runBlocking {
        val id = deviceProfile()
        val r = scaffolder.propose(id, request) as ScaffoldResult.Draft
        assertEquals(1, r.attempts)
        assertFalse(r.truncated)
        val d = r.draft
        assertEquals(listOf("s1", "s2", "s3"), d.skills.map { it.id })
        assertEquals("s1", d.skill("s2")!!.parentId)
        assertEquals(listOf("s2"), d.skill("s3")!!.prerequisites)
        assertEquals(listOf(Difficulty.APPLY, Difficulty.TRANSFER), d.skill("s3")!!.difficulties)
        assertEquals("Year 5", d.levels.single().label)
        assertEquals("user-document", d.meta.source)
        assertEquals(emptyList<String>(), d.problems())
        assertEquals(1, calls.size)
    }

    @Test fun `accepts a reply wrapped in a markdown fence`() = runBlocking {
        val id = deviceProfile()
        replies += { "Here it is:\n```json\n$good\n```" }
        assertTrue(scaffolder.propose(id, request) is ScaffoldResult.Draft)
    }

    @Test fun `invalid then valid on retry gives a draft and the retry lists the problems`() = runBlocking {
        val id = deviceProfile()
        replies += { missingPrereq }
        val r = scaffolder.propose(id, request) as ScaffoldResult.Draft
        assertEquals(2, r.attempts)
        assertEquals(2, calls.size)
        assertFalse(calls[0].third.contains("previous reply"))
        assertTrue(calls[1].third.contains("Skill 's1': missing prerequisite 's9'"))
    }

    @Test fun `a cycle or bad json twice returns an error and no draft`() = runBlocking {
        val id = deviceProfile()
        replies += { cyclic }
        replies += { "not json at all" }
        val r = scaffolder.propose(id, request)
        assertEquals(ScaffoldResult.Invalid(listOf("The reply is not a JSON object")), r)
        assertEquals(2, calls.size)
        replies += { cyclic }
        replies += { cyclic }
        val c = scaffolder.propose(id, request) as ScaffoldResult.Invalid
        assertTrue(c.errors.toString(), c.errors.any { it.startsWith("Prerequisite cycle") })
    }

    @Test fun `duplicate ids and too many skills are invalid`() = runBlocking {
        val id = deviceProfile()
        val dup = """{"subjects":[{"id":"m","title":"M"}],"skills":[{"id":"a","subject":"m","title":"A"},{"id":"a","subject":"m","title":"B"}]}"""
        replies += { dup }
        replies += { dup }
        val r = scaffolder.propose(id, request) as ScaffoldResult.Invalid
        assertTrue(r.errors.contains("Duplicate skill id 'a'"))
        val many = """{"subjects":[{"id":"m","title":"M"}],"skills":[${(1..151).joinToString(",") { """{"id":"k$it","subject":"m","title":"T$it"}""" }}]}"""
        replies += { many }
        replies += { many }
        assertTrue((scaffolder.propose(id, request) as ScaffoldResult.Invalid).errors.single().contains("at most 150"))
    }

    @Test fun `a model failure is reported and not retried`() = runBlocking {
        val id = deviceProfile()
        replies += { throw AiException.ModelNotInstalled(dev.pfongkye.ideas.ai.Capability.STRUCTURING) }
        assertTrue(scaffolder.propose(id, request) is ScaffoldResult.ModelError)
        assertEquals(1, calls.size)
    }

    @Test fun `an empty document sends nothing`() = runBlocking {
        val id = deviceProfile()
        assertEquals(ScaffoldResult.EmptyDocument, scaffolder.propose(id, request.copy(documentText = "  \n ")))
        assertTrue(calls.isEmpty())
    }

    @Test fun `the prompt holds the document and the parameters and not another profile`() = runBlocking {
        val other = profile("Secret Sibling")
        fx.settings.setStep(other, LearnStep.TREE_SCAFFOLDING, StepChoice(LearnProvider.ON_DEVICE))
        val id = deviceProfile()
        scaffolder.propose(id, request.copy(language = "fr", level = "5e", subject = "Maths"))
        val (_, system, user) = calls.single()
        assertTrue(user.contains("Chapter 1: Fractions\nChapter 2: Decimals"))
        assertTrue(user.startsWith("<document>") && user.endsWith("</document>"))
        assertTrue(system.contains("5e") && system.contains("Maths") && system.contains("French"))
        assertFalse(system.contains("{{"))
        assertFalse((system + user).contains("Secret Sibling"))
        assertFalse((system + user).contains("Ana"))
    }

    @Test fun `strict mode tells the model to add nothing beyond the document and open mode does not`() = runBlocking {
        val id = deviceProfile()
        scaffolder.propose(id, request)
        scaffolder.propose(id, request.copy(strictToDocument = false))
        assertTrue(calls[0].second.contains(CurriculumScaffolder.STRICT_RULE))
        assertFalse(calls[1].second.contains(CurriculumScaffolder.STRICT_RULE))
        assertTrue(calls[1].second.contains(CurriculumScaffolder.OPEN_RULE))
    }

    @Test fun `a long document is cut to the limit of the device and flagged`() = runBlocking {
        val id = deviceProfile()
        val long = "a".repeat(CurriculumScaffolder.MAX_CHARS_ON_DEVICE + 500)
        val r = scaffolder.propose(id, request.copy(documentText = long)) as ScaffoldResult.Draft
        assertTrue(r.truncated)
        assertEquals(CurriculumScaffolder.MAX_CHARS_ON_DEVICE, calls.single().third.count { it == 'a' })
    }

    @Test fun `privacy on-device only blocks the cloud and nothing is sent`() = runBlocking {
        val id = profile()
        fx.settings.setStep(id, LearnStep.TREE_SCAFFOLDING, StepChoice(LearnProvider.OPENROUTER, "some/model"))
        fx.settings.setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false, confirmed = false)
        assertEquals(ScaffoldResult.Blocked(LearnBlock.MODULE_ON_DEVICE_ONLY), scaffolder.propose(id, request))
        assertTrue(calls.isEmpty())
    }

    @Test fun `the global switch blocks a following profile`() = runBlocking {
        val id = profile()
        fx.settings.setStep(id, LearnStep.TREE_SCAFFOLDING, StepChoice(LearnProvider.OPENROUTER, "some/model"))
        global = true
        assertEquals(ScaffoldResult.Blocked(LearnBlock.GLOBAL_SWITCH), scaffolder.propose(id, request))
        assertTrue(calls.isEmpty())
    }

    @Test fun `allow cloud after the first-use dialog sends the call to the cloud`() = runBlocking {
        val id = profile()
        fx.settings.setStep(id, LearnStep.TREE_SCAFFOLDING, StepChoice(LearnProvider.OPENROUTER, "some/model"))
        fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = false, confirmed = false)
        val first = scaffolder.propose(id, request)
        assertTrue(first is ScaffoldResult.NeedsFirstUse)
        assertTrue(calls.isEmpty())
        gate.acknowledgeFirstUse(id, Provider.OPENROUTER)
        assertTrue(scaffolder.propose(id, request) is ScaffoldResult.Draft)
        assertEquals(LearnAiDecision.UseCloud(Provider.OPENROUTER, "some/model"), calls.single().first)
    }

    @Test fun `the device runs whatever the privacy value`() = runBlocking {
        val id = deviceProfile()
        fx.settings.setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false, confirmed = false)
        global = true
        assertTrue(scaffolder.propose(id, request) is ScaffoldResult.Draft)
        assertEquals(LearnAiDecision.UseDevice, calls.single().first)
    }

    @Test fun `the prompt file has every placeholder the scaffolder fills`() {
        val text = CurriculumTestSupport.prompts.load(CurriculumScaffolder.PROMPT).text
        for (p in listOf("level", "subject", "language", "scope")) assertTrue(p, text.contains("{{$p}}"))
    }
}
