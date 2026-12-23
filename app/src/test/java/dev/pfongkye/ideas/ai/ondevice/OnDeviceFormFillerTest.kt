package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.Prompt
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.RawFill
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/** On-device voice filling with a fake engine: LiteRT-LM does not load under Robolectric, so a real model is not covered. */
class OnDeviceFormFillerTest {
    private val model = testModel(id = "gemma-4-e2b-it")
    private val catalogue = ModelCatalogue(listOf(model))

    private class Prompts : PromptLoader {
        override fun load(name: String) = Prompt(name, File("src/main/assets/prompts/$name.txt").readText().trim())
    }

    private class Log {
        var loads = 0
        val jsonPrompts = mutableListOf<String>()
        val plainPrompts = mutableListOf<String>()
        val schemas = mutableListOf<String>()
    }

    private class FakeEngine(val replies: ArrayDeque<String>, val log: Log, val jsonFails: Boolean = false) : OnDeviceEngine {
        override suspend fun transcribe(wav: ByteArray, prompt: String): String = error("not used")

        override suspend fun generate(prompt: String): String {
            log.plainPrompts += prompt
            return replies.removeFirstOrNull() ?: error("no reply left")
        }

        override suspend fun generateJson(prompt: String, schema: String): String {
            if (jsonFails) throw IllegalStateException("no constrained decoding")
            log.jsonPrompts += prompt
            log.schemas += schema
            return replies.removeFirstOrNull() ?: error("no reply left")
        }

        override suspend fun readImage(image: ByteArray, prompt: String): String = error("not used")

        override fun close() = Unit
    }

    private fun filler(replies: List<String>, installed: Boolean = true, jsonFails: Boolean = false, notes: MutableList<String> = mutableListOf()): Pair<OnDeviceFormFiller, Log> {
        val store = ModelStore(tempDir())
        if (installed) {
            store.modelDir(model).mkdirs()
            store.installedFile(model).writeBytes(ByteArray(10))
        }
        val log = Log()
        val queue = ArrayDeque(replies)
        val runtime = onDeviceRuntime { _, _ ->
            log.loads++
            FakeEngine(queue, log, jsonFails)
        }
        return OnDeviceFormFiller(catalogue, store, runtime, Prompts(), diagnostics = { notes += it }) to log
    }

    private fun text(i: Int, label: String = "Champ $i", page: Int = 0) =
        FillTarget("p${page + 1}t$i", page, TargetKind.TEXT, label, current = "VALEUR-EXISTANTE", rect = PageRect(1f, 2f, 3f, 4f))

    private val reply1 = """{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"}]}"""

    @Test
    fun notInstalledThrowsAndLoadsNothing() = runTest {
        val (f, log) = filler(emptyList(), installed = false)
        try {
            f.fill("le nom c'est Dupont", listOf(text(1, "NOM")), "fr")
            fail("expected ModelNotInstalled")
        } catch (e: AiException.ModelNotInstalled) {
            assertEquals(Capability.FORM_FILLING, e.capability)
        }
        assertEquals(0, log.loads)
    }

    @Test
    fun oneConstrainedCallWithTheTranscriptAndTheLabelsOnly() = runTest {
        val (f, log) = filler(listOf(reply1))
        val out = f.fill("le nom c'est Dupont", listOf(text(1, "NOM"), text(2, "PRÉNOM")), "fr")
        assertEquals(listOf(RawFill("p1t1", "Dupont", "Dupont")), out)
        assertEquals(1, log.loads)
        assertEquals(1, log.jsonPrompts.size)
        assertTrue(log.schemas.single().contains("targetId"))
        val prompt = log.jsonPrompts.single()
        assertTrue(prompt.contains("p1t1 | text | NOM"))
        assertTrue(prompt.contains("p1t2 | text | PRÉNOM"))
        assertTrue(prompt.contains("le nom c'est Dupont"))
        assertTrue(prompt.contains("Language: fr"))
        assertFalse(prompt.contains("VALEUR-EXISTANTE"))
        assertFalse(prompt.contains("{{"))
    }

    @Test
    fun aGroupIsDescribedWithItsOptions() = runTest {
        val (f, log) = filler(listOf("""{"fills":[]}"""))
        val group = FillTarget("p1t1", 0, TargetKind.CHECK_GROUP, "GARÇON / FILLE", listOf(TargetOption("GARÇON"), TargetOption("FILLE")))
        assertEquals(emptyList<RawFill>(), f.fill("une fille", listOf(group), null))
        assertTrue(log.jsonPrompts.single().contains("p1t1 | choice | GARÇON / FILLE | options: GARÇON; FILLE"))
    }

    @Test
    fun nothingToDoMeansNoModelLoad() = runTest {
        val (f, log) = filler(emptyList())
        assertEquals(emptyList<RawFill>(), f.fill("   ", listOf(text(1)), "fr"))
        assertEquals(emptyList<RawFill>(), f.fill("bonjour", emptyList(), "fr"))
        assertEquals(0, log.loads)
    }

    @Test
    fun moreThanThirtyTargetsOnAPageAreSplitAndTheEngineIsLoadedOnce() = runTest {
        val (f, log) = filler(listOf("""{"fills":[{"targetId":"p1t1","value":"a","quote":"a"}]}""", """{"fills":[{"targetId":"p1t31","value":"b","quote":"b"}]}"""))
        val out = f.fill("a b", List(45) { text(it + 1) }, "fr")
        assertEquals(listOf("p1t1", "p1t31"), out.map { it.targetId })
        assertEquals(2, log.jsonPrompts.size)
        assertEquals(1, log.loads)
        assertEquals(30, log.jsonPrompts[0].lines().count { it.startsWith("p1t") && it.contains(" | text | ") })
        assertEquals(15, log.jsonPrompts[1].lines().count { it.startsWith("p1t") && it.contains(" | text | ") })
    }

    @Test
    fun targetsOfTwoPagesAreNotMixedInOneCall() = runTest {
        val (f, log) = filler(listOf("""{"fills":[]}""", """{"fills":[]}"""))
        f.fill("bonjour", listOf(text(1), text(1, page = 1)), "fr")
        assertEquals(2, log.jsonPrompts.size)
    }

    @Test
    fun anUnreadableReplyIsRetriedOnceAsTwoSmallerLists() = runTest {
        val (f, log) = filler(
            listOf(
                "Je ne comprends pas.",
                """{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"}]}""",
                """{"fills":[{"targetId":"p1t4","value":"Marie","quote":"Marie"}]}""",
            ),
        )
        val out = f.fill("Dupont Marie", List(4) { text(it + 1) }, "fr")
        assertEquals(listOf("p1t1", "p1t4"), out.map { it.targetId })
        assertEquals(3, log.jsonPrompts.size)
        // The retries carry two targets each.
        assertEquals(2, log.jsonPrompts[1].lines().count { it.startsWith("p1t") && it.contains(" | text | ") })
        assertEquals(2, log.jsonPrompts[2].lines().count { it.startsWith("p1t") && it.contains(" | text | ") })
    }

    @Test
    fun aSingleTargetIsRepeatedOnceAndThenFailsAsInvalidOutput() = runTest {
        val (f, log) = filler(listOf("nope", "still nope"))
        try {
            f.fill("Dupont", listOf(text(1)), "fr")
            fail("expected InvalidOutput")
        } catch (e: AiException.InvalidOutput) {
            assertFalse(e.message.orEmpty().contains("Dupont"))
        }
        assertEquals(2, log.jsonPrompts.size)
    }

    @Test
    fun aRetryThatStillFailsFailsTheCall() = runTest {
        val (f, _) = filler(listOf("nope", "nope", "nope"))
        try {
            f.fill("Dupont", List(2) { text(it + 1) }, "fr")
            fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
    }

    @Test
    fun aReplyCutOffKeepsTheCompleteEntriesWithoutARetry() = runTest {
        val (f, log) = filler(listOf("""{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"},{"targetId":"p1t2","value":"Mar"""))
        val out = f.fill("Dupont Marie", listOf(text(1), text(2)), "fr")
        assertEquals(listOf("p1t1"), out.map { it.targetId })
        assertEquals(1, log.jsonPrompts.size)
    }

    @Test
    fun withoutConstrainedDecodingThePlainCallIsUsedAndOnlyTheClassIsLogged() = runTest {
        val notes = mutableListOf<String>()
        val (f, log) = filler(listOf(reply1), jsonFails = true, notes = notes)
        val out = f.fill("le nom c'est Dupont", listOf(text(1, "NOM")), "fr")
        assertEquals(1, out.size)
        assertEquals(1, log.plainPrompts.size)
        assertTrue(notes.single().contains("IllegalStateException"))
        assertFalse(notes.single().contains("Dupont"))
    }
}
