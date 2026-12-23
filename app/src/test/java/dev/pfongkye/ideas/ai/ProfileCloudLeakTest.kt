package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.gemini.GeminiFormFiller
import dev.pfongkye.ideas.ai.openai.OpenAiFormFiller
import dev.pfongkye.ideas.ai.openrouter.OpenRouterFormFiller
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.voice.ApplyReport
import dev.pfongkye.ideas.pdf.voice.DictationRunner
import dev.pfongkye.ideas.pdf.voice.ExtractionResult
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.SectionHeading
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.VfDisclosure
import dev.pfongkye.ideas.pdf.voice.VfRecorder
import dev.pfongkye.ideas.pdf.voice.VfSpeech
import dev.pfongkye.ideas.pdf.voice.VoiceFillFlow
import dev.pfongkye.ideas.pdf.voice.VoiceFillState
import dev.pfongkye.ideas.profile.FakeProfileCrypto
import dev.pfongkye.ideas.profile.Person
import dev.pfongkye.ideas.profile.PersonType
import dev.pfongkye.ideas.profile.Profile
import dev.pfongkye.ideas.profile.ProfileLoad
import dev.pfongkye.ideas.profile.ProfileMatcher
import dev.pfongkye.ideas.profile.ProfileStore
import dev.pfongkye.ideas.profile.StandardFields
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * N4 for the saved details: with a profile full of distinctive values, no request of a cloud form filler holds any of
 * them, nor the name of a person or a field of the profile, even after the profile filled the form and the user went
 * on by speaking. The profile is also kept out of the other steps by construction: no cloud code imports it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileCloudLeakTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val sentinels = mapOf(
        "last_name" to "ZXQ-LASTNAME-7741", "first_name" to "ZXQ-FIRSTNAME-7742", "birth_date" to "2013-11-23", "address" to "ZXQ-ADDRESS-7743 impasse du Test",
        "phone" to "0612345678", "email" to "zxq7744@example.test", "social_security" to "299129900011122", "allergies" to "ZXQ-ALLERGY-7745",
        "school" to "ZXQ-SCHOOL-7746", "employer" to "ZXQ-EMPLOYER-7747", "iban" to "FR7600000000000000ZXQ7748",
    )
    private val names = listOf("ZXQ-NAME-ME", "ZXQ-NAME-CHILD")
    private val profile = Profile(
        listOf(
            Person("me", PersonType.ME, names[0], sentinels),
            Person("kid", PersonType.CHILD, names[1], sentinels),
        ),
    )

    private val catalogue = StandardFields.parse(File("src/main/assets/${StandardFields.ASSET}").readText())

    private fun label(id: String, text: String, top: Float) =
        FillTarget(id, 0, TargetKind.TEXT, text, rect = PageRect(120f, top, 300f, top + 12), labelRect = PageRect(40f, top, 118f, top + 12))

    private val form = listOf(label("p1t1", "NOM :", 100f), label("p1t2", "ADRESSE :", 120f), label("p1t3", "Observations :", 140f))

    private fun geminiReply(text: String) =
        """{"candidates":[{"content":{"parts":[{"text":${JsonPrimitive(text)}}]},"finishReason":"STOP"}]}"""

    private fun chatReply(text: String) = """{"choices":[{"message":{"content":${JsonPrimitive(text)}}}]}"""

    private val answer = """{"fills":[{"targetId":"p1t3","value":"Merci","quote":"merci"}]}"""

    private suspend fun TestScope.runFlow(filler: FormFiller, store: ProfileStore): Int {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val runner = DictationRunner(VfRecorder(), { VfSpeech(mutableListOf("les observations c'est merci")) }, File(tmp.root, "d"), { "fr" }, backgroundScope, io = dispatcher)
        val flow = VoiceFillFlow(
            scope = backgroundScope, dictation = runner, readiness = { FormFillingReadiness.ReadyCloud(Provider.GEMINI) }, disclosure = VfDisclosure(seen = true),
            extract = { ExtractionResult.Found(form, positioned = true, headings = listOf(SectionHeading(0, 80f, "1 - ENFANT"))) },
            filler = { filler }, apply = { items, _ -> ApplyReport(applied = items.size) }, language = { "fr" },
            profile = { (store.load() as? ProfileLoad.Loaded)?.profile },
            matcher = ProfileMatcher(catalogue),
        )
        flow.beginProfile()
        runCurrent()
        val review = flow.state.value as VoiceFillState.Review
        // The profile did fill the form on the phone.
        assertTrue(review.review.items.any { it.value.contains("ZXQ") })
        flow.speakTheRest()
        flow.startRecording()
        advanceTimeBy(500)
        flow.stopRecording()
        runCurrent()
        flow.fill()
        // The request goes through a real socket on another thread.
        repeat(200) {
            runCurrent()
            if (flow.state.value !is VoiceFillState.Filling) return@repeat
            Thread.sleep(25)
        }
        return review.review.items.size
    }

    private fun assertNoLeak(server: MockWebServer) {
        assertTrue("a request was expected", server.requestCount > 0)
        repeat(server.requestCount) {
            val request = server.takeRequest()
            val whole = request.url.toString() + request.headers.toString() + request.body!!.utf8()
            (sentinels.values + names + "Alice-secret").forEach { assertFalse("leaked $it", whole.contains(it)) }
            assertFalse(whole.contains("2013-11-23") || whole.contains("23/11/2013"))
            assertFalse(whole.contains("ZXQ"))
            assertFalse(whole.contains("birth_date") || whole.contains("social_security"))
        }
    }

    private fun store(): ProfileStore = ProfileStore(File(tmp.root, "profile"), FakeProfileCrypto()).also { it.save(profile) }

    @Test
    fun geminiNeverReceivesTheProfile() = runTest {
        val server = newServer(json(geminiReply(answer)))
        val config = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.CLOUD))
        runFlow(GeminiFormFiller(gatewayFor(config), config, FakePromptLoader(), server.url("/").toString()), store())
        assertNoLeak(server)
    }

    @Test
    fun openAiNeverReceivesTheProfile() = runTest {
        val server = newServer(json(chatReply(answer)))
        val config = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.CLOUD))
        runFlow(OpenAiFormFiller(gatewayFor(config), config, FakePromptLoader(), server.url("/").toString()), store())
        assertNoLeak(server)
    }

    @Test
    fun openRouterNeverReceivesTheProfile() = runTest {
        val server = newServer(json(chatReply(answer)))
        val config = FakeConfig(modes = mutableMapOf(Capability.FORM_FILLING to ProcessingMode.CLOUD))
        runFlow(OpenRouterFormFiller(gatewayFor(config), config, FakePromptLoader(), server.url("/").toString()), store())
        assertNoLeak(server)
    }

    @Test
    fun noCloudFillerCanReceiveThePeopleOfTheProfile() {
        listOf(GeminiFormFiller::class, OpenAiFormFiller::class, OpenRouterFormFiller::class).forEach {
            assertFalse("${it.simpleName} must not take saved details", ProfileAwareFormFiller::class.java.isAssignableFrom(it.java))
        }
    }

    @Test
    fun noCodeOutsideTheFormFillingPathReadsTheProfile() {
        val allowed = setOf("ai/FormFiller.kt", "ai/ondevice/OnDeviceFormFiller.kt")
        val root = File("src/main/java/dev/pfongkye/ideas")
        val users = listOf("ai", "search", "data", "capture", "backup").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.map { it to it.readText() }.toList()
        }.filter { (_, text) -> text.contains("ideas.profile") || text.contains("ProfileStore") }
            .map { (f, _) -> f.relativeTo(root).path }
        assertEquals(emptyList<String>(), users.filterNot { it in allowed })
        // The on-device filler only knows the interface, never the profile classes.
        assertFalse(File(root, "ai/ondevice/OnDeviceFormFiller.kt").readText().contains("ideas.profile"))
        assertFalse(File(root, "ai/FormFiller.kt").readText().contains("ideas.profile"))
    }
}
