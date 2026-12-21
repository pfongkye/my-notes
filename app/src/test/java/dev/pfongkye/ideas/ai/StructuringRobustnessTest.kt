package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.OnDeviceEngine
import dev.pfongkye.ideas.ai.ondevice.OnDeviceStructurer
import dev.pfongkye.ideas.ai.ondevice.ModelCatalogue
import dev.pfongkye.ideas.ai.ondevice.ModelStore
import dev.pfongkye.ideas.ai.ondevice.onDeviceRuntime
import dev.pfongkye.ideas.ai.ondevice.tempDir
import dev.pfongkye.ideas.ai.ondevice.testModel
import dev.pfongkye.ideas.ai.pipeline.TruncationNote
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class StructuringRobustnessTest {
    private fun invalid(text: String): AiException.InvalidOutput =
        try {
            IdeaDraftParser.parse(text)
            fail("expected InvalidOutput for $text")
            error("unreachable")
        } catch (e: AiException.InvalidOutput) {
            e
        }

    /** The on-device way: a reply that was cut off is repaired. */
    private fun onDevice(text: String) = IdeaDraftParser.parse(text, allowTruncated = true)

    @Test
    fun aReplyCutInsideAUnicodeEscapeIsRepaired() {
        listOf("\\u", "\\u0", "\\u00", "\\u004").forEach { cut ->
            val d = onDevice("{\"title\":\"T\",\"body_md\":\"caf$cut")
            assertEquals("caf", d.bodyMd)
            assertTrue(d.truncated)
        }
        // A complete escape and an escaped backslash followed by u are kept.
        assertEquals("caf\u00e9", onDevice("{\"title\":\"T\",\"body_md\":\"caf\\u00e9").bodyMd)
        assertEquals("a\\u00", onDevice("{\"title\":\"T\",\"body_md\":\"a\\\\u00").bodyMd)
    }

    @Test
    fun cloudParsingStaysStrictForCutOffReplies() {
        invalid("""{"title":"Solar bench","summary":"A bench.","body_md":"- Charges phones\n- Lights at ni""")
        invalid("""{"title":"T","body_md":"b","tags":["a","b""")
        assertEquals("Solar bench", IdeaDraftParser.parse(DRAFT_JSON).title)
    }

    @Test
    fun truncatedInsideBodyKeepsWhatWasWritten() {
        val d = onDevice("""{"title":"Solar bench","summary":"A bench.","body_md":"- Charges phones\n- Lights at ni""")
        assertEquals("Solar bench", d.title)
        assertEquals("A bench.", d.summary)
        assertEquals("- Charges phones\n- Lights at ni", d.bodyMd)
        assertTrue(d.truncated)
    }

    @Test
    fun truncatedAfterBodyDropsTheHalfWrittenKeyAndKeepsTags() {
        val d = onDevice("""{"title":"T","summary":"s","body_md":"b","tags":["a","b"],"open_que""")
        assertEquals(listOf("a", "b"), d.tags)
        assertEquals(emptyList<String>(), d.openQuestions)
        assertTrue(d.truncated)
    }

    @Test
    fun truncatedInsideArrayAndAfterColon() {
        val inArray = onDevice("""{"title":"T","body_md":"b","tags":["a","b""")
        assertEquals(listOf("a", "b"), inArray.tags)
        val afterColon = onDevice("""{"title":"T","body_md":"b","summary":""")
        assertEquals("", afterColon.summary)
        assertEquals("b", afterColon.bodyMd)
        val afterComma = onDevice("""{"title":"T","body_md":"b",""")
        assertEquals("T", afterComma.title)
    }

    @Test
    fun truncatedAfterABackslashAndInsideOpenQuestions() {
        val d = onDevice("{\"title\":\"T\",\"body_md\":\"line\\")
        assertEquals("line", d.bodyMd)
        val q = onDevice("""{"title":"T","body_md":"b","tags":[],"open_questions":["Why?","How""")
        assertEquals(listOf("Why?", "How"), q.openQuestions)
    }

    @Test
    fun rawNewlinesAndTrailingCommasAreRepaired() {
        val d = IdeaDraftParser.parse("{\"title\":\"T\",\n\"body_md\":\"- a\n- b\",\n\"tags\":[\"x\",],\n}")
        assertEquals("- a\n- b", d.bodyMd)
        assertEquals(listOf("x"), d.tags)
        assertFalse(d.truncated)
    }

    @Test
    fun proseBeforeAndAfterIsIgnored() {
        val d = IdeaDraftParser.parse("Sure! Here you go:\n```json\n{\"title\":\"T\",\"body_md\":\"b\"}\n```\nHope that helps {really}.")
        assertEquals("T", d.title)
        assertFalse(d.truncated)
    }

    @Test
    fun echoedInputWithBracesBeforeTheCardIsSkipped() {
        val echoed = "## Diagram 1 (Mermaid)\n```mermaid\nflowchart TD\n  A{Choice} --> B\n```\n\nINPUT ends. "
        val d = IdeaDraftParser.parse(echoed + """{"title":"Flow","summary":"s","body_md":"```mermaid\nflowchart TD\n  A{Choice} --> B\n```","tags":["flow"],"open_questions":[]}""")
        assertEquals("Flow", d.title)
        assertTrue(d.bodyMd.contains("A{Choice} --> B"))
    }

    @Test
    fun echoedJsonWithoutCardFieldsDoesNotHideTheCard() {
        val d = IdeaDraftParser.parse("""{"note":"x"} {"title":"T","body_md":"b"}""")
        assertEquals("T", d.title)
    }

    @Test
    fun titleOnlyOrBodyOnlyIsKept() {
        val bodyOnly = onDevice("""{"body_md":"# Big plan\nmore","tags":[""")
        assertEquals("Big plan", bodyOnly.title)
        val titleOnly = onDevice("""{"title":"Just a title","summary":"s""")
        assertEquals("s", titleOnly.bodyMd)
    }

    @Test
    fun noTitleAndNoBodyIsStillInvalid() {
        invalid("I think the idea is great.")
        invalid("{")
        invalid("""{"summary":"only a summary","tags":["a"]}""")
        invalid("""{"title":"","body_md":""}""")
        invalid("")
    }

    // Structurer: retry and diagnostics

    private val model = testModel(id = "gemma-4-e2b-it").copy(supportsAudio = true)

    private class Prompts : PromptLoader {
        override fun load(name: String) = Prompt(name, "PROMPT $name lang={{language}}\nINPUT:\n{{input}}")
    }

    private val schemas = mutableListOf<String>()
    private var constrainedFails = false

    private fun structurer(replies: List<String>, prompts: MutableList<String>, notes: MutableList<String> = mutableListOf()): OnDeviceStructurer {
        val store = ModelStore(tempDir())
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(10))
        val queue = ArrayDeque(replies)
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String) = error("unused")
                override suspend fun generate(prompt: String): String {
                    prompts += prompt
                    return queue.removeFirst()
                }
                override suspend fun generateJson(prompt: String, schema: String): String {
                    schemas += schema
                    if (constrainedFails) throw IllegalStateException("no grammar support")
                    return generate(prompt)
                }
                override suspend fun readImage(image: ByteArray, prompt: String) = error("unused")
                override fun close() = Unit
            }
        }
        return OnDeviceStructurer(ModelCatalogue(listOf(model)), store, runtime, Prompts(), diagnostics = { notes += it })
    }

    @Test
    fun theFirstTryUsesTheCardPromptAndTheRetryUsesTheBriefPromptWithLessInput() = runTest {
        val prompts = mutableListOf<String>()
        val s = structurer(listOf(DRAFT_JSON, DRAFT_JSON), prompts)
        val long = (1..400).joinToString("\n") { "line $it of a long document" }
        val big = long
        assertTrue(big.length in (OnDeviceStructurer.RETRY_MAX_INPUT_CHARS + 1)..16_000)
        val first = s.structure(CaptureContent(big, "en"))
        val retry = s.structureRetry(CaptureContent(big, "en"))
        assertTrue(prompts[0].startsWith("PROMPT ${PromptNames.STRUCTURE_ON_DEVICE} "))
        assertTrue(prompts[1].startsWith("PROMPT ${PromptNames.STRUCTURE_ON_DEVICE_RETRY} "))
        assertTrue(prompts[1].length < prompts[0].length)
        assertTrue(prompts[1].length <= OnDeviceStructurer.RETRY_MAX_INPUT_CHARS + 100)
        assertFalse(first.truncated)
        assertTrue(retry.truncated)
        assertEquals(PromptNames.STRUCTURE_ON_DEVICE_RETRY, retry.promptVersion)
    }

    @Test
    fun onlyTheRetryAsksForConstrainedJsonAndFallsBackWhenThatFails() = runTest {
        val prompts = mutableListOf<String>()
        val notes = mutableListOf<String>()
        val s = structurer(listOf(DRAFT_JSON, DRAFT_JSON, DRAFT_JSON), prompts, notes)
        s.structure(CaptureContent("note", null))
        assertTrue(schemas.isEmpty())
        s.structureRetry(CaptureContent("note", null))
        assertEquals(1, schemas.size)
        assertTrue(schemas.single().contains("body_md"))
        constrainedFails = true
        assertEquals("Solar bench", s.structureRetry(CaptureContent("note", null)).title)
        assertEquals(3, prompts.size)
        assertTrue(notes.single().startsWith("constrained decoding failed"))
    }

    @Test
    fun aTruncatedFirstReplyIsRetriedAndTheCompleteCardWins() = runTest {
        val prompts = mutableListOf<String>()
        val cut = """{"title":"Cut","body_md":"half"""
        val d = structurer(listOf(cut, DRAFT_JSON), prompts).structure(CaptureContent("note", null))
        assertEquals("Solar bench", d.title)
        assertFalse(d.truncated)
        assertTrue(prompts[1].startsWith("PROMPT ${PromptNames.STRUCTURE_ON_DEVICE_RETRY} "))
        assertEquals(1, schemas.size)
    }

    @Test
    fun aTruncatedRetryOrAnUnreadableRetryKeepsTheFirstRepairedCard() = runTest {
        val cut = """{"title":"Cut","body_md":"half"""
        val both = structurer(listOf(cut, """{"title":"Cut2","body_md":"less"""), mutableListOf()).structure(CaptureContent("note", null))
        assertEquals("Cut", both.title)
        assertTrue(both.truncated)
        val unreadable = structurer(listOf(cut, "no json here"), mutableListOf()).structure(CaptureContent("note", null))
        assertEquals("Cut", unreadable.title)
    }

    @Test
    fun aShortInputIsNotCutOnRetry() = runTest {
        val prompts = mutableListOf<String>()
        val s = structurer(listOf(DRAFT_JSON), prompts)
        val d = s.structureRetry(CaptureContent("a short note", null))
        assertFalse(d.truncated)
        assertTrue(prompts.single().endsWith("INPUT:\na short note"))
    }

    @Test
    fun anUnreadableReplyCarriesDiagnosticsAndIsLoggedWithoutContent() = runTest {
        val prompts = mutableListOf<String>()
        val notes = mutableListOf<String>()
        val reply = "Let me think about the secret plan " + "x".repeat(400)
        val s = structurer(listOf(reply), prompts, notes)
        try {
            s.structure(CaptureContent("secret input", "en"))
            fail("expected InvalidOutput")
        } catch (e: AiException.InvalidOutput) {
            val d = e.diagnostics!!
            assertEquals(reply.length, d.replyChars)
            assertFalse(d.endsWithBrace)
            assertEquals(12, d.inputChars)
            assertEquals(150, d.head.length)
            assertEquals(150, d.tail.length)
            assertEquals("invalid_output", e.errorKey)
            val decoded = StructuringDiagnostics.fromArgs(StoredError.parse(e.toStoredError())!!.args)
            assertEquals(d, decoded)
        }
        val line = notes.single()
        assertTrue(line.contains("replyChars=${reply.length}"))
        assertFalse(line.contains("secret"))
        assertFalse(line.contains("Let me think"))
    }

    @Test
    fun diagnosticsSurviveBarsAndLineBreaksInTheReply() {
        val d = StructuringDiagnostics.of("a|b\nc {", "prompt", 5, retry = true)
        val stored = AiException.InvalidOutput("x", d).toStoredError()
        val back = StructuringDiagnostics.fromArgs(StoredError.parse(stored)!!.args)!!
        assertEquals("a/b c {", back.head)
        assertTrue(back.retry)
        assertFalse(back.endsWithBrace)
        assertNull(StructuringDiagnostics.fromArgs(listOf("1")))
    }

    @Test
    fun providerInvalidOutputKeepsItsMessageAndHasNoKey() {
        val e = AiException.InvalidOutput("The provider blocked the request")
        assertNull(e.errorKey)
        assertEquals("The provider blocked the request", e.toStoredError())
    }

    @Test
    fun truncationNoteFollowsTheCaptureLanguage() {
        assertTrue(TruncationNote.forLanguage("fr-FR").startsWith("_Note : "))
        assertTrue(TruncationNote.forLanguage(null).startsWith("_Note: "))
        assertNotEquals(TruncationNote.forLanguage("fr"), TruncationNote.forLanguage("en"))
        assertNotNull(File("src/main/assets/prompts/structure-ondevice-retry.v1.txt").takeIf { it.exists() })
    }
}
