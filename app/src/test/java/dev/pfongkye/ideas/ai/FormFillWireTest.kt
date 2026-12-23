package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.TokenBudget
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class FormFillWireTest {
    private fun text(i: Int, page: Int = 0, label: String = "Champ $i") = FillTarget("p${page + 1}t$i", page, TargetKind.TEXT, label)

    @Test
    fun schemaListsTheThreeKeysAndForbidsOthers() {
        val item = FormFillWire.schema["properties"]!!.jsonObject["fills"]!!.jsonObject["items"]!!.jsonObject
        assertEquals(listOf("targetId", "value", "quote"), item["required"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("false", item["additionalProperties"]!!.jsonPrimitive.content)
        assertEquals("false", FormFillWire.schema["additionalProperties"]!!.jsonPrimitive.content)
    }

    @Test
    fun describeSendsOnlyIdKindLabelAndOptions() {
        val target = FillTarget(
            "p1t4", 0, TargetKind.CHECK_GROUP, "GARÇON | FILLE",
            options = listOf(TargetOption("GARÇON", PageRect(1f, 2f, 3f, 4f), 7), TargetOption("FILLE")),
            current = "SECRET-CURRENT", rect = PageRect(10f, 20f, 30f, 40f), labelRect = PageRect(5f, 6f, 7f, 8f), fieldIndex = 9,
        )
        val line = FormFillWire.describe(target)
        assertEquals("p1t4 | choice | GARÇON / FILLE | options: GARÇON; FILLE", line)
        val message = FormFillWire.userMessage("elle s'appelle Marie", listOf(text(1, label = "NOM"), target))
        assertFalse(message.contains("SECRET-CURRENT"))
        assertTrue(message.contains("p1t1 | text | NOM"))
        assertTrue(message.contains("elle s'appelle Marie"))
    }

    @Test
    fun parsesACleanReply() {
        val parsed = FormFillWire.parse("""{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"}]}""")!!
        assertEquals(listOf(RawFill("p1t1", "Dupont", "Dupont")), parsed.fills)
        assertFalse(parsed.truncated)
        assertEquals(emptyList<RawFill>(), FormFillWire.parse("""{"fills":[]}""")!!.fills)
    }

    @Test
    fun parsesWhatASmallModelWrites() {
        val fenced = "Voici la réponse :\n```json\n{\"fills\":[{\"id\":\"p1t1\",\"value\":\"Dupont\"},{\"targetId\":\"p1t2\",\"value\":12,\"quote\":null}],}\n```"
        assertEquals(listOf(RawFill("p1t1", "Dupont"), RawFill("p1t2", "12")), FormFillWire.parse(fenced)!!.fills)
        val bare = """[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"}]"""
        assertEquals(listOf(RawFill("p1t1", "Dupont", "Dupont")), FormFillWire.parse(bare)!!.fills)
        // Entries with no id or no value are skipped.
        assertEquals(1, FormFillWire.parse("""{"fills":[{"value":"x"},{"targetId":"p1t1","value":""},{"targetId":"p1t3","value":"ok"}]}""")!!.fills.size)
    }

    @Test
    fun aReplyCutOffInTheMiddleKeepsTheCompleteEntriesOnly() {
        val cut = """{"fills":[{"targetId":"p1t1","value":"Dupont","quote":"Dupont"},{"targetId":"p1t2","value":"Mar"""
        val parsed = FormFillWire.parse(cut)!!
        assertTrue(parsed.truncated)
        assertEquals(listOf("p1t1"), parsed.fills.map { it.targetId })
    }

    @Test
    fun noListMeansNull() {
        assertNull(FormFillWire.parse("Je ne sais pas."))
        assertNull(FormFillWire.parse("""{"title":"x","body_md":"y"}"""))
        assertNull(FormFillWire.parse(""))
    }

    @Test
    fun chunksOfAtMostThirtyTargetsFromOnePage() {
        val targets = List(70) { text(it + 1) } + List(5) { text(it + 1, page = 1) }
        val chunks = FormFillWire.chunk(targets, transcriptChars = 200, maxInputChars = 1_000_000)
        assertEquals(listOf(30, 30, 10, 5), chunks.map { it.size })
        assertEquals(targets, chunks.flatten())
        assertTrue(chunks.all { c -> c.map { it.page }.distinct().size == 1 })
    }

    @Test
    fun chunksFitTheCharacterBudget() {
        val targets = List(20) { text(it + 1, label = "Un libellé assez long pour compter $it") }
        val line = FormFillWire.describe(targets[0]).length + 1
        val chunks = FormFillWire.chunk(targets, transcriptChars = 500, maxInputChars = 500 + line * 4 + 10)
        assertTrue(chunks.all { it.size <= 4 })
        assertEquals(targets, chunks.flatten())
        for (c in chunks) assertTrue(500 + FormFillWire.describe(c).length + 1 <= 500 + line * 4 + 10)
    }

    @Test
    fun aTranscriptThatLeavesNoRoomIsTooLong() {
        try {
            FormFillWire.chunk(listOf(text(1)), transcriptChars = 10_000, maxInputChars = 10_005)
            fail("expected OnDeviceInputTooLong")
        } catch (_: AiException.OnDeviceInputTooLong) {
        }
    }

    @Test
    fun everyOnDeviceCallFitsTheEightThousandTokenWindow() {
        val prompt = File("src/main/assets/prompts/fill-form-ondevice.v1.txt").readText().trim()
        val room = TokenBudget.maxInputChars(prompt.length)
        val targets = List(100) { i ->
            FillTarget("p1t${i + 1}", 0, TargetKind.CHECK_GROUP, "Un libellé de champ particulièrement long numéro $i", List(4) { TargetOption("Option longue $it") })
        }
        val transcript = "Une dictée assez longue. ".repeat(700)
        val chunks = FormFillWire.chunk(targets, transcript.length, room)
        assertTrue(chunks.size > 4)
        for (c in chunks) {
            val total = prompt.length + transcript.length + FormFillWire.describe(c).length
            val tokens = TokenBudget.estimateTokens(total) + TokenBudget.OUTPUT_TOKENS + TokenBudget.MARGIN_TOKENS
            assertTrue("$tokens tokens", tokens <= TokenBudget.CONTEXT_TOKENS)
        }
        assertNotNull(chunks.first())
    }

    @Test
    fun theOnDevicePromptKeepsTheFrenchConventionsAndTheCloudPromptToo() {
        for (name in listOf("fill-form.v1", "fill-form-ondevice.v1")) {
            val p = File("src/main/assets/prompts/$name.txt").readText()
            assertTrue(name, p.contains("JJ/MM/AAAA"))
            assertTrue(name, p.contains("06 12 34 56 78"))
            assertTrue(name, p.contains("{{language}}"))
            assertFalse(name, p.contains("—"))
        }
        assertTrue(File("src/main/assets/prompts/fill-form-ondevice.v1.txt").readText().let { it.contains("{{targets}}") && it.contains("{{transcript}}") })
    }
}
