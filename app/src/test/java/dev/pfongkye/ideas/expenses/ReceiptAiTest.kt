package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class ReceiptAiTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 24)
    private val fixture = javaClass.getResource("/receipts/intermarche-cestas-2026-12-24.txt")!!.readText()

    private class Fake(val replies: MutableList<() -> String>) : ReceiptTextModel {
        val users = mutableListOf<String>()
        override suspend fun complete(system: String, user: String): String {
            users += user
            return replies.removeAt(0)()
        }
    }

    private fun fake(vararg replies: String) = Fake(replies.map { r -> { r } }.toMutableList())

    private fun extractor(model: ReceiptTextModel) = ReceiptAiExtractor(model, "system")

    private fun lineJson(name: String, q: String, unit: String?, up: Long, total: Long, da: Long = 0, dp: Int? = null) =
        """{"name":"$name","quantity":$q,"unit":${unit?.let { "\"$it\"" } ?: "null"},"unit_price":$up,"total":$total,"discount_amount":$da,"discount_percent":${dp ?: "null"}}"""

    private fun receiptJson(total: Long?, vararg lines: String) = """{"merchant":"SHOP","date":"2026-12-24","total":${total ?: "null"},"lines":[${lines.joinToString(",")}]}"""

    private val good = receiptJson(1000, lineJson("A", "2", null, 300, 600), lineJson("B", "0.500", "kg", 800, 400))

    private fun fixtureJson(): String {
        val lines = ReceiptLineItems.parse(fixture).map { l ->
            lineJson(l.name, (l.quantity.milli / 1000.0).toString(), l.quantity.unit, l.unitPriceMinor, l.totalMinor, l.discounts.sumOf { it.amountMinor }, l.discounts.firstNotNullOfOrNull { it.percent })
        }
        return receiptJson(14944, *lines.toTypedArray())
    }

    // Parser

    @Test
    fun parsesValidJsonIgnoringUnknownFieldsAndFences() {
        val r = ReceiptAiParser.parse("Here:\n```json\n${good.replace("\"merchant\"", "\"extra\":1,\"merchant\"")}\n```")!!
        assertEquals(2, r.lines.size)
        assertEquals(2000L, r.lines[0].quantity.milli)
        assertTrue(r.lines[0].quantity.isCount)
        assertEquals(500L, r.lines[1].quantity.milli)
        assertEquals("kg", r.lines[1].quantity.unit)
        assertEquals(1000L, r.totalMinor)
        assertEquals(LocalDate.of(2026, 12, 24), r.date)
        assertEquals("SHOP", r.merchant)
    }

    @Test
    fun rejectsInvalidReplies() {
        assertNull(ReceiptAiParser.parse("not json"))
        assertNull(ReceiptAiParser.parse("""{"lines":[]}"""))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("", "1", null, 1, 1))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "0", null, 1, 1))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "-1", null, 1, 1))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "1.5", null, 1, 1))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "1", null, 1, -5))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "1", null, 1, 1).replace("\"unit_price\":1", "\"unit_price\":1.5"))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "1", null, 100, 100, da = 200))))
        assertNull(ReceiptAiParser.parse(receiptJson(1, lineJson("A", "1", null, 100, 100, da = 10, dp = 150))))
        assertNull(ReceiptAiParser.parse(receiptJson(-4, lineJson("A", "1", null, 1, 1))))
    }

    // Extractor

    @Test
    fun validJsonThatAddsUpHasNoWarning() = runBlocking {
        val model = fake(good)
        val result = extractor(model).extract("text", 2, 1000)!!
        assertTrue(result.check!!.ok)
        assertEquals(1, model.users.size)
    }

    @Test
    fun invalidJsonThenRetryThenOk() = runBlocking {
        val model = fake("nope", good)
        val result = extractor(model).extract("text", 2, 1000)!!
        assertEquals(2, result.receipt.lines.size)
        assertTrue(model.users[1].contains("not valid JSON"))
    }

    @Test
    fun invalidTwiceGivesNull() = runBlocking {
        val model = fake("nope", "still nope")
        assertNull(extractor(model).extract("text", 2, 1000))
        assertEquals(2, model.users.size)
    }

    @Test
    fun mismatchThenCorrectedRetry() = runBlocking {
        val wrong = receiptJson(1000, lineJson("A", "2", null, 300, 600), lineJson("B", "1", "kg", 800, 800))
        val model = fake(wrong, good)
        val result = extractor(model).extract("text", 2, 1000)!!
        assertTrue(result.check!!.ok)
        assertEquals(400L, result.receipt.lines[1].totalMinor)
        assertTrue(model.users[1].contains("Check failed"))
        assertTrue(model.users[1].contains("4.00"))
    }

    @Test
    fun mismatchStillWrongKeepsLinesWithDifference() = runBlocking {
        val wrong = receiptJson(1000, lineJson("A", "2", null, 300, 600), lineJson("B", "1", "kg", 800, 800))
        val model = fake(wrong, wrong)
        val result = extractor(model).extract("text", 2, 1000)!!
        assertFalse(result.check!!.ok)
        assertEquals(400L, result.check!!.differenceMinor)
        assertEquals(2, result.receipt.lines.size)
        assertEquals(2, model.users.size)
    }

    @Test
    fun modelFailureGivesNull() = runBlocking {
        val model = Fake(mutableListOf({ throw AiException.MissingApiKey(dev.pfongkye.ideas.ai.Provider.OPENAI) }, { throw AiException.MissingApiKey(dev.pfongkye.ideas.ai.Provider.OPENAI) }))
        assertNull(extractor(model).extract("text", 2, 1000))
    }

    // Analyser

    private val offlineText = "Monoprix\nPAIN 2,00\nLAIT 3,00\nTOTAL TTC 5,00\n22/12/2026"

    @Test
    fun noExtractorKeepsOfflineLines() = runBlocking {
        val f = tmp.newFile("a.txt").also { it.writeText(offlineText) }
        val out = ReceiptAnalyser({ error("no reader") }, { null }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertFalse(out.byAi)
        assertEquals(2, out.lines.size)
        assertEquals(500L, out.draft.amountMinor)
    }

    @Test
    fun blockedModelFallsBackToOfflineLines() = runBlocking {
        val f = tmp.newFile("b.txt").also { it.writeText(offlineText) }
        val blocked = ReceiptTextModel { _, _ -> throw AiException.CloudBlocked("on-device only") }
        val out = ReceiptAnalyser({ error("no reader") }, { null }, lineExtractor = { extractor(blocked) }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertFalse(out.byAi)
        assertEquals(2, out.lines.size)
    }

    @Test
    fun fixtureEndToEndWithFakeModel() = runBlocking {
        val f = tmp.newFile("c.txt").also { it.writeText(fixture) }
        val model = fake(fixtureJson())
        val out = ReceiptAnalyser({ error("no reader") }, { null }, lineExtractor = { extractor(model) }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertTrue(out.byAi)
        assertEquals(14944L, out.draft.amountMinor)
        assertTrue(out.check!!.ok)
        assertEquals(32, out.lines.sumOf { it.quantity.count })
        val mascarpone = out.lines.first { it.name.startsWith("GALBANI") }
        assertEquals(2, mascarpone.quantity.count)
        assertEquals(155L, mascarpone.discounts.sumOf { it.amountMinor })
        assertEquals(60, mascarpone.discounts.first().percent)
        assertEquals(6, out.lines.first { it.name.startsWith("KIWI") }.quantity.count)
        val lime = out.lines.first { it.name.startsWith("LIME") }
        assertEquals(80L, lime.quantity.milli)
        assertEquals("kg", lime.quantity.unit)
    }

    @Test
    fun scannedReceiptTextFromImageReaderGoesThroughModel() = runBlocking {
        val reader = object : ImageReader {
            override suspend fun read(file: File, mimeType: String, lang: String?) = ImageContent(offlineText, null, "t", "m")
        }
        val model = fake(receiptJson(500, lineJson("PAIN", "1", null, 200, 200), lineJson("LAIT", "1", null, 300, 300)))
        val out = ReceiptAnalyser({ reader }, { null }, lineExtractor = { extractor(model) }).analyse(tmp.newFile("d.jpg"), today, emptyList(), 2) as ReceiptOutcome.Read
        assertTrue(out.byAi)
        assertNotNull(out.check)
    }

    @Test
    fun badModelLinesKeepAnOfflineReadingThatAddsUp() = runBlocking {
        val f = tmp.newFile("e.txt").also { it.writeText(offlineText) }
        val wrong = receiptJson(500, lineJson("PAIN", "1", null, 200, 200))
        val model = fake(wrong, wrong)
        val out = ReceiptAnalyser({ error("no reader") }, { null }, lineExtractor = { extractor(model) }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertFalse(out.byAi)
        assertEquals(2, out.lines.size)
    }

    @Test
    fun mismatchWarningIsKeptWhenOfflineIsNoBetter() = runBlocking {
        val text = "Shop\nTOTAL TTC 9,00\n22/12/2026"
        val f = tmp.newFile("g.txt").also { it.writeText(text) }
        val wrong = receiptJson(900, lineJson("PAIN", "1", null, 200, 200))
        val model = fake(wrong, wrong)
        val out = ReceiptAnalyser({ error("no reader") }, { null }, lineExtractor = { extractor(model) }).analyse(f, today, emptyList(), 2) as ReceiptOutcome.Read
        assertTrue(out.byAi)
        assertEquals(-700L, out.check!!.differenceMinor)
    }
}
