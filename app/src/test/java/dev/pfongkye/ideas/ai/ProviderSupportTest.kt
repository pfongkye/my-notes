package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.openrouter.CloudModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProviderSupportTest {
    @Test
    fun everyProviderIsInTheMatrixForEveryStep() {
        for (provider in Provider.entries) for (capability in Capability.entries) {
            assertTrue("$provider $capability", ProviderSupport.supports(provider, capability))
        }
        assertEquals(Provider.entries, ProviderSupport.providersFor(Capability.SPEECH_TO_TEXT))
    }

    @Test
    fun catalogueModalitiesDecideTheWarning() {
        val text = CloudModel("a/text", "T", inputModalities = setOf("text"), outputModalities = setOf("text"))
        val vision = CloudModel("a/vision", "V", inputModalities = setOf("text", "image"), outputModalities = setOf("text"))
        val stt = CloudModel("a/stt", "S", inputModalities = setOf("audio"), outputModalities = setOf("transcription"))
        assertNull(ModelKnowledge.warning(Capability.STRUCTURING, text))
        assertEquals(ModelWarning.NO_IMAGE_INPUT, ModelKnowledge.warning(Capability.IMAGE_READING, text))
        assertNull(ModelKnowledge.warning(Capability.IMAGE_READING, vision))
        assertEquals(ModelWarning.NOT_A_TEXT_MODEL, ModelKnowledge.warning(Capability.STRUCTURING, stt))
        assertEquals(ModelWarning.NOT_A_SPEECH_MODEL, ModelKnowledge.warning(Capability.SPEECH_TO_TEXT, vision))
        assertNull(ModelKnowledge.warning(Capability.SPEECH_TO_TEXT, stt))
    }

    @Test
    fun idPatternsWarnAboutObviousMismatches() {
        assertEquals(ModelWarning.SPEECH_ONLY_MODEL, ModelKnowledge.warning(Capability.STRUCTURING, "whisper-1"))
        assertEquals(ModelWarning.SPEECH_ONLY_MODEL, ModelKnowledge.warning(Capability.IMAGE_READING, "gpt-transcribe"))
        assertEquals(ModelWarning.NOT_A_TEXT_MODEL, ModelKnowledge.warning(Capability.STRUCTURING, "text-embedding-3-small"))
        assertNull(ModelKnowledge.warning(Capability.STRUCTURING, "gemini-3.8-flash"))
        assertNull(ModelKnowledge.warning(Capability.SPEECH_TO_TEXT, "anything"))
    }

    // The shipped recommendations

    private val shipped get() = CloudRecommended.parse(File("src/main/assets/${CloudRecommended.ASSET_PATH}").readText())

    @Test
    fun shippedRecommendationsCoverEveryProviderAndStep() {
        for (provider in Provider.entries) for (capability in Capability.entries) {
            val picks = shipped.forStep(provider, capability)
            assertTrue("$provider $capability", picks.isNotEmpty())
            assertEquals("one balanced pick for $provider $capability", 1, picks.count { it.reasonKind == RecommendReason.BALANCED })
            assertTrue(picks.all { it.checked.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) })
        }
        for (capability in listOf(Capability.STRUCTURING, Capability.IMAGE_READING)) {
            val reasons = shipped.forStep(Provider.OPENROUTER, capability).mapNotNull { it.reasonKind }.toSet()
            assertEquals(RecommendReason.entries.toSet(), reasons)
        }
    }

    @Test
    fun existingDefaultsStayTheBalancedPicks() {
        fun balanced(p: Provider, c: Capability) = shipped.forStep(p, c).single { it.reasonKind == RecommendReason.BALANCED }.id
        assertEquals("gemini-3.8-flash", balanced(Provider.GEMINI, Capability.STRUCTURING))
        assertEquals("gpt-transcribe", balanced(Provider.OPENAI, Capability.SPEECH_TO_TEXT))
        assertEquals("gpt-5.4-mini", balanced(Provider.OPENAI, Capability.IMAGE_READING))
    }

    @Test
    fun balancedPicksMatchTheDefaultsInAiDefaultsXml() {
        val xml = File("src/main/res/values/ai_defaults.xml").readText()
        for (provider in Provider.entries) for (capability in Capability.entries) {
            val name = "ai_default_model_${provider.name.lowercase()}_${capability.name.lowercase()}"
            val default = Regex("""name="$name"[^>]*>([^<]+)<""").find(xml)?.groupValues?.get(1)
            val balanced = shipped.forStep(provider, capability).single { it.reasonKind == RecommendReason.BALANCED }.id
            assertEquals(name, balanced, default)
        }
    }

    @Test
    fun parserDropsUnknownProvidersStepsAndReasons() {
        val parsed = CloudRecommended.parse(
            """{"models":[
              {"id":"a","name":"A","step":"STRUCTURING","provider":"OPENROUTER","reason":"cheap","checked":"2026-12-22","extra":1},
              {"id":"b","name":"B","step":"STRUCTURING","provider":"FUTURE","reason":"cheap","checked":"2026-12-22"},
              {"id":"c","name":"C","step":"DRAWING","provider":"OPENROUTER","reason":"cheap","checked":"2026-12-22"},
              {"id":"d","name":"D","step":"STRUCTURING","provider":"OPENROUTER","reason":"fastest","checked":"2026-12-22"}
            ]}""",
        )
        assertEquals(listOf("a"), parsed.models.map { it.id })
        assertFalse(parsed.forStep(Provider.OPENROUTER, Capability.STRUCTURING).isEmpty())
    }
}
