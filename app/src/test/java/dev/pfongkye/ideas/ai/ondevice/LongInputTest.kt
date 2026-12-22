package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.DRAFT_JSON
import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.pipeline.CondensedNote
import dev.pfongkye.ideas.ai.pipeline.TruncationNote
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class LongInputTest {
    private val model = testModel(id = "gemma-4-e2b-it").copy(supportsAudio = true)

    /** The real prompt files, so the budget is checked with their real size. */
    private class FilePrompts : PromptLoader {
        override fun load(name: String) = Prompt(name, File("src/main/assets/prompts/$name.txt").readText().trim())
    }

    private val sent = mutableListOf<String>()

    private fun structurer(reply: () -> String = { DRAFT_JSON }, condenseReply: (Int) -> String = { "- note $it" }, diagnostics: (String) -> Unit = {}): OnDeviceStructurer {
        val store = ModelStore(tempDir())
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(10))
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String) = error("unused")
                override suspend fun generate(prompt: String): String {
                    sent += prompt
                    return if (prompt.startsWith("Write a short note")) condenseReply(sent.size) else reply()
                }
                override suspend fun readImage(image: ByteArray, prompt: String) = error("unused")
                override fun close() = Unit
            }
        }
        return OnDeviceStructurer(ModelCatalogue(listOf(model)), store, runtime, FilePrompts(), diagnostics)
    }

    private fun page(n: Int, chars: Int) = "Page $n: " + "word ".repeat(chars / 5)

    private fun assertEveryCallFits() {
        sent.forEach {
            val tokens = TokenBudget.estimateTokens(it.length) + TokenBudget.OUTPUT_TOKENS + TokenBudget.MARGIN_TOKENS
            assertTrue("call of ${it.length} chars is $tokens tokens", tokens <= TokenBudget.CONTEXT_TOKENS)
        }
    }

    @Test
    fun budgetMaths() {
        assertEquals(8192, TokenBudget.CONTEXT_TOKENS)
        assertEquals(3, TokenBudget.estimateTokens(9))
        assertEquals(4, TokenBudget.estimateTokens(10))
        assertEquals((8192 - 900 - 500 - 100) * 3, TokenBudget.maxInputChars(300))
        assertEquals(0, TokenBudget.maxInputChars(100_000))
        assertEquals(24_000, TokenBudget.HARD_MAX_CHARS)
    }

    @Test
    fun chunksKeepSectionsThenSplitParagraphsThenAnywhere() {
        val text = "## Text from image or document 1\n" + "a".repeat(100) + "\n\n## Text from image or document 2\n" + "b".repeat(100)
        assertEquals(1, TokenBudget.chunk(text, 1000).size)
        val two = TokenBudget.chunk(text, 150)
        assertEquals(2, two.size)
        assertTrue(two[0].contains("a") && !two[0].contains("b"))
        val paragraphs = TokenBudget.chunk("p1 ".repeat(30) + "\n\n" + "p2 ".repeat(30), 100)
        assertTrue(paragraphs.all { it.length <= 100 })
        val solid = TokenBudget.chunk("x".repeat(250), 100)
        assertEquals(listOf(100, 100, 50), solid.map { it.length })
        assertEquals(0, TokenBudget.chunk("   ", 100).size)
    }

    @Test
    fun everyChunkFitsAndNoTextIsLost() {
        val text = (1..6).joinToString("\n\n") { "## Text from image or document $it\n" + page(it, 4000) }
        val chunks = TokenBudget.chunk(text, TokenBudget.CHUNK_MAX_CHARS)
        assertTrue(chunks.all { it.length <= TokenBudget.CHUNK_MAX_CHARS })
        assertEquals(text.filter { !it.isWhitespace() }, chunks.joinToString("").filter { !it.isWhitespace() })
    }

    @Test
    fun shortInputUsesOneCallAndIsNotFlagged() = runTest {
        val draft = structurer().structure(CaptureContent("a short idea", "en"))
        assertEquals(1, sent.size)
        assertFalse(draft.condensed)
    }

    @Test
    fun sixPagesAreCondensedThenStructuredWithEveryCallInTheBudget() = runTest {
        val pages = (1..6).map { page(it, 3900) }
        val mermaid = "graph TD\n  A --> B"
        val note = "[Pages 7 to 9 of 9 were not read: the on-device reader reads the first 6 pages only.]"
        val input = CaptureContent("", "fr", documents = pages.dropLast(1) + (pages.last() + "\n\n" + note), diagrams = listOf(mermaid))
        val draft = structurer { "- note $it" }.structure(input)
        assertTrue(draft.condensed)
        assertTrue(sent.size > 2)
        val condenseCalls = sent.dropLast(1)
        assertTrue(condenseCalls.all { it.startsWith("Write a short note") && !it.contains("graph TD") && !it.contains("were not read") })
        val last = sent.last()
        assertTrue(last.contains("- note 1") && last.contains("```mermaid\ngraph TD\n  A --> B\n```"))
        assertTrue(last.contains(note))
        assertTrue(last.indexOf("- note 1") < last.lastIndexOf("```mermaid"))
        assertEquals(PromptNames.STRUCTURE_ON_DEVICE, draft.promptVersion)
        assertEveryCallFits()
    }

    @Test
    fun oversizedNotesAreCutToTheBudget() = runTest {
        val input = CaptureContent("", "en", documents = (1..6).map { page(it, 3900) })
        structurer { "n".repeat(5000) }.structure(input)
        assertEveryCallFits()
    }

    @Test
    fun retryOfALongInputCondensesAndStaysInBudget() = runTest {
        val input = CaptureContent("", "en", documents = (1..6).map { page(it, 3900) })
        val s = structurer()
        val draft = s.structureRetry(input)
        assertTrue(draft.condensed)
        assertEquals(PromptNames.STRUCTURE_ON_DEVICE_RETRY, draft.promptVersion)
        assertEveryCallFits()
    }

    @Test
    fun aLongTranscriptWithADiagramAndNoDocumentsKeepsTheDiagramAsTheSuffix() = runTest {
        val mermaid = "graph TD\n  A --> B"
        val input = CaptureContent("spoken ".repeat(3200), "en", diagrams = listOf(mermaid))
        val draft = structurer().structure(input)
        assertTrue(draft.condensed)
        val last = sent.last()
        assertTrue(last.contains("```mermaid\ngraph TD\n  A --> B\n```"))
        assertFalse(last.contains("spoken spoken"))
        assertFalse(last.contains("## Voice transcript"))
        assertTrue(sent.dropLast(1).none { it.contains("graph TD") })
        assertEveryCallFits()
    }

    @Test
    fun theRetryKeepsTheDiagramWholeWhenItShortensTheText() = runTest {
        val mermaid = "graph TD\n" + "  A --> B\n".repeat(30) + "  B --> END"
        val input = CaptureContent("", "en", documents = listOf((1..400).joinToString("\n") { "line $it of a long document" }), diagrams = listOf(mermaid))
        val draft = structurer().structureRetry(input)
        assertTrue(draft.truncated)
        assertTrue(sent.single().contains("  B --> END\n```"))
        assertTrue(sent.single().length <= OnDeviceStructurer.RETRY_MAX_INPUT_CHARS + 1500)
    }

    @Test
    fun theRetryReusesTheNotesOfTheFirstTry() = runTest {
        val input = CaptureContent("", "en", documents = (1..6).map { page(it, 3900) })
        val s = structurer()
        s.structure(input)
        val condenseCalls = sent.count { it.startsWith("Write a short note") }
        assertTrue(condenseCalls > 1)
        s.structureRetry(input)
        assertEquals(condenseCalls, sent.count { it.startsWith("Write a short note") })
        assertEquals(condenseCalls + 2, sent.size)
        assertEveryCallFits()
    }

    @Test
    fun inputBeyondTheHardMaximumIsRefusedBeforeAnyCall() = runTest {
        val input = CaptureContent("x".repeat(TokenBudget.HARD_MAX_CHARS + 1), "en")
        try {
            structurer().structure(input)
            fail("expected OnDeviceInputTooLong")
        } catch (_: AiException.OnDeviceInputTooLong) {
        }
        assertEquals(0, sent.size)
    }

    @Test
    fun denseDocumentsAreCutForStructuringOnlyAndTheCardIsFlagged() = runTest {
        val note = "[Pages 7 to 9 of 9 were not read: the on-device reader reads the first 6 pages only.]"
        val input = CaptureContent("", "en", documents = listOf("word ".repeat(10_000) + "\n\n" + note))
        val draft = structurer().structure(input)
        assertTrue(draft.truncated)
        assertTrue(sent.last().contains(note))
        // A complete reply is not retried, although the card is flagged.
        assertEquals(1, sent.count { !it.startsWith("Write a short note") })
        assertEveryCallFits()
    }

    @Test
    fun aRetryThatFailsKeepsTheFirstCardAndLogsWhy() = runTest {
        var calls = 0
        val lines = mutableListOf<String>()
        val input = CaptureContent("hello", "en")
        val draft = structurer(reply = { if (calls++ == 0) "{\"title\":\"T\",\"summary\":\"cut" else error("engine failed") }, diagnostics = { lines += it }).structure(input)
        assertTrue(draft.truncated)
        assertEquals("T", draft.title)
        assertTrue(lines.toString(), lines.any { it.contains("retry failed") && it.contains("Unexpected") })
        assertTrue(lines.none { it.contains("engine failed") })
    }

    @Test
    fun diagramsDoNotCountTowardsTheHardMaximum() = runTest {
        val input = CaptureContent("short", "en", diagrams = listOf("graph TD\n" + "A --> B\n".repeat(100)))
        assertFalse(structurer().structure(input).condensed)
    }

    @Test
    fun condensedNoteIsLocalised() {
        assertTrue(CondensedNote.forLanguage("fr-FR").contains("Brute"))
        assertTrue(CondensedNote.forLanguage(null).contains("Raw view"))
        for (note in listOf(CondensedNote.forLanguage("fr"), CondensedNote.forLanguage("en"), TruncationNote.forLanguage("fr"), TruncationNote.forLanguage("en"))) {
            assertTrue(note, note.none { it == '_' || it == '*' })
        }
    }

    @Test
    fun readerAsksThePreparerForTheChosenPageLimit() = runTest {
        val store = ModelStore(tempDir())
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(10))
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String) = error("unused")
                override suspend fun generate(prompt: String) = error("unused")
                override suspend fun readImage(image: ByteArray, prompt: String) = "text"
                override fun close() = Unit
            }
        }
        val asked = mutableListOf<Int>()
        val preparer = ImagePreparer { _, _, max ->
            asked += max
            PreparedImages(List(max) { byteArrayOf(1) }, PagePlan.of(9, max))
        }
        val reader = OnDeviceImageReader(ModelCatalogue(listOf(model)), store, runtime, FilePrompts(), preparer = preparer, maxPdfPages = { 3 })
        val result = reader.read(File("a.pdf"), "application/pdf", null)
        assertEquals(listOf(3), asked)
        assertTrue(result.text.contains("Pages 4 to 9 of 9 were not read"))
    }

    @Test
    fun readerKeepsTheFullTextOfADensePage() = runTest {
        val store = ModelStore(tempDir())
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(10))
        val dense = "dense ".repeat(1_000).trim()
        val runtime = onDeviceRuntime { _, _ ->
            object : OnDeviceEngine {
                override suspend fun transcribe(wav: ByteArray, prompt: String) = error("unused")
                override suspend fun generate(prompt: String) = error("unused")
                override suspend fun readImage(image: ByteArray, prompt: String) = dense
                override fun close() = Unit
            }
        }
        val preparer = ImagePreparer { _, _, _ -> PreparedImages(listOf(byteArrayOf(1)), PagePlan.of(1, 1)) }
        val reader = OnDeviceImageReader(ModelCatalogue(listOf(model)), store, runtime, FilePrompts(), preparer = preparer)
        val result = reader.read(File("a.pdf"), "application/pdf", null)
        assertTrue(dense.length > TokenBudget.PAGE_MAX_CHARS)
        assertTrue(result.text.contains(dense))
    }

    @Test
    fun pageChoicesAreOneThreeSixAndCloudPromptsAreUntouched() {
        assertEquals(listOf(1, 3, 6), ImageSizing.PDF_PAGE_CHOICES)
        assertTrue(File("src/main/assets/prompts/condense-ondevice.v1.txt").exists())
        assertFalse(File("src/main/assets/prompts/condense-ondevice.v1.txt").readText().contains("```"))
    }
}
