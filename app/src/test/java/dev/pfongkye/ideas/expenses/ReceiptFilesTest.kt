package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate

class ReceiptFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 23)
    private val receipt = "Monoprix\nTOTAL TTC 12,30\n22/12/2026"

    private class Reader(val answer: () -> String = { "Monoprix\nTOTAL TTC 12,30\n22/12/2026" }) : ImageReader {
        val files = mutableListOf<File>()
        val mimes = mutableListOf<String>()
        override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
            files += file
            mimes += mimeType
            assertTrue("the page file exists while it is read", file.isFile)
            return ImageContent(answer(), null, "test", "m")
        }
    }

    private class FakePdf(val pages: List<String>, val failRender: Boolean = false) : ReceiptPdf {
        var closed = false
        val rendered = mutableListOf<Int>()
        override val pageCount get() = pages.size
        override suspend fun text(page: Int) = pages[page]
        override suspend fun renderJpeg(page: Int, maxEdgePx: Int, dest: File) {
            if (failRender) throw java.io.IOException("render")
            assertEquals(ReceiptAnalyser.MAX_EDGE_PX, maxEdgePx)
            rendered += page
            dest.writeText("jpeg")
        }
        override fun close() { closed = true }
    }

    private fun analyser(reader: () -> ImageReader, pdf: (File) -> ReceiptPdf = { throw IllegalStateException("no pdf") }) =
        ReceiptAnalyser(reader, { "fr" }, tempDir = File(tmp.root, "cache"), openPdf = pdf)

    private fun run(a: ReceiptAnalyser, f: File) = runBlocking { a.analyse(f, today, emptyList(), 2) }
    private fun problem(o: ReceiptOutcome) = (o as ReceiptOutcome.Failed).problem

    @Test
    fun kindComesFromTheExtension() {
        assertEquals(ReceiptKind.PDF, ReceiptKind.ofName("a.PDF"))
        assertEquals(ReceiptKind.TEXT, ReceiptKind.ofName("a.txt"))
        assertEquals(ReceiptKind.IMAGE, ReceiptKind.ofName("a.jpg"))
        assertEquals(ReceiptKind.IMAGE, ReceiptKind.ofName("old-name-without-extension"))
        assertEquals(ReceiptKind.IMAGE, ReceiptKind.ofName(null))
    }

    @Test
    fun acceptedTypesAreImagesPdfAndText() {
        assertEquals("jpg", ReceiptTypes.extensionOf("image/jpeg"))
        assertEquals("pdf", ReceiptTypes.extensionOf("application/pdf"))
        assertEquals("txt", ReceiptTypes.extensionOf("text/plain"))
        assertNull(ReceiptTypes.extensionOf("audio/mp4"))
        assertNull(ReceiptTypes.extensionOf("application/zip"))
        assertNull(ReceiptTypes.extensionOf(null))
    }

    @Test
    fun pdfHeaderIsChecked() {
        val pdf = tmp.newFile("a.pdf").apply { writeText("%PDF-1.7\n...") }
        val fake = tmp.newFile("b.pdf").apply { writeText("hello") }
        assertTrue(ReceiptTypes.startsLikePdf(pdf))
        assertFalse(ReceiptTypes.startsLikePdf(fake))
        assertFalse(ReceiptTypes.startsLikePdf(null))
    }

    @Test
    fun textDecodingHandlesEncodings() {
        assertEquals("Café 12,30", ReceiptText.decode("Café 12,30".toByteArray(Charsets.UTF_8)))
        assertEquals("Café 12,30", ReceiptText.decode(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Café 12,30".toByteArray()))
        assertEquals("Café 12,30", ReceiptText.decode("Café 12,30".toByteArray(Charset("windows-1252"))))
        assertEquals("Café", ReceiptText.decode(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Café".toByteArray(Charsets.UTF_16LE)))
    }

    private fun Charset(name: String) = java.nio.charset.Charset.forName(name)

    @Test
    fun binaryAndEmptyTextAreRefused() {
        fun problem(bytes: ByteArray) = try { ReceiptText.decode(bytes); null } catch (e: ReceiptFileException) { e.problem }
        assertEquals(ReceiptProblem.ENCODING, problem(ByteArray(100) { if (it % 3 == 0) 0 else 65 }))
        assertEquals(ReceiptProblem.ENCODING, problem(ByteArray(200) { (it % 7).toByte() }))
        assertEquals(ReceiptProblem.NO_TEXT, problem(ByteArray(0)))
        assertEquals(ReceiptProblem.NO_TEXT, problem(" \n\t ".toByteArray()))
    }

    @Test
    fun hugeTextIsCutWithoutBreakingACharacter() {
        val big = "é".repeat(ReceiptText.MAX_BYTES) // 2 bytes each, so the cut can fall inside a character
        val text = ReceiptText.decode(big.toByteArray())
        assertTrue(text.length in (ReceiptText.MAX_BYTES / 2 - 2)..(ReceiptText.MAX_BYTES / 2))
        assertTrue(text.all { it == 'é' })
    }

    @Test
    fun textFileIsParsedWithoutTheReader() {
        val file = tmp.newFile("r.txt").apply { writeText(receipt) }
        val outcome = run(analyser({ throw AssertionError("reader must not be asked for") }), file)
        val draft = (outcome as ReceiptOutcome.Read).draft
        assertEquals(1230L, draft.amountMinor)
    }

    @Test
    fun textFileOfTheIntermarcheReceiptGivesTheLinesOffline() {
        val text = javaClass.getResource("/receipts/intermarche-cestas-2026-12-24.txt")!!.readText()
        val file = tmp.newFile("i.txt").apply { writeText(text) }
        val outcome = run(analyser({ throw AssertionError("reader must not be asked for") }), file) as ReceiptOutcome.Read
        assertEquals(14944L, outcome.draft.amountMinor)
        assertEquals(ReceiptLineItems.parse(text), outcome.lines)
        assertTrue(outcome.lines.any { it.name.contains("MASCARPONE") && it.quantity.count == 2 })
    }

    @Test
    fun badTextFilesGiveProblems() {
        val a = analyser({ throw AssertionError("reader") })
        assertEquals(ReceiptProblem.ENCODING, problem(run(a, tmp.newFile("b.txt").apply { writeBytes(ByteArray(300) { 0 }) })))
        assertEquals(ReceiptProblem.NO_TEXT, problem(run(a, tmp.newFile("e.txt"))))
    }

    @Test
    fun textLayerPdfIsParsedWithoutTheReader() {
        val pdf = FakePdf(listOf(receipt))
        val outcome = run(analyser({ throw AssertionError("reader") }, { pdf }), tmp.newFile("r.pdf"))
        assertEquals(1230L, (outcome as ReceiptOutcome.Read).draft.amountMinor)
        assertTrue(pdf.rendered.isEmpty())
        assertTrue(pdf.closed)
    }

    @Test
    fun scannedPdfIsRenderedPageByPageUpToTheCap() {
        val reader = Reader()
        val pdf = FakePdf(List(10) { "" })
        val a = analyser({ reader }, { pdf })
        val outcome = run(a, tmp.newFile("s.pdf"))
        assertEquals(1230L, (outcome as ReceiptOutcome.Read).draft.amountMinor)
        assertEquals(listOf(0, 1, 2), pdf.rendered)
        assertEquals(3, reader.files.size)
        assertEquals(listOf("image/jpeg", "image/jpeg", "image/jpeg"), reader.mimes)
        assertTrue("page files are deleted", reader.files.none { it.exists() })
        assertTrue(pdf.closed)
    }

    @Test
    fun scannedPdfWithFewCharactersIsAScan() {
        val reader = Reader()
        run(analyser({ reader }, { FakePdf(listOf(" 3 \n")) }), tmp.newFile("s.pdf"))
        assertEquals(1, reader.files.size)
    }

    @Test
    fun scanWithoutTextFromTheReaderIsNoText() {
        val reader = Reader { "  " }
        assertEquals(ReceiptProblem.NO_TEXT, problem(run(analyser({ reader }, { FakePdf(listOf("", "")) }), tmp.newFile("s.pdf"))))
    }

    @Test
    fun scanProblemsOfTheReaderAreReportedAndPagesAreCleaned() {
        var n = 0
        val reader = Reader { if (n++ == 1) throw AiException.Network(RuntimeException()) else receipt }
        val outcome = run(analyser({ reader }, { FakePdf(listOf("", "", "")) }), tmp.newFile("s.pdf"))
        assertEquals(ReceiptProblem.NETWORK, problem(outcome))
        assertTrue(reader.files.none { it.exists() })
    }

    @Test
    fun noReaderMeansNoRendering() {
        val pdf = FakePdf(listOf(""))
        val outcome = run(analyser({ throw AiException.MissingApiKey(Provider.GEMINI) }, { pdf }), tmp.newFile("s.pdf"))
        assertEquals(ReceiptProblem.NO_KEY, problem(outcome))
        assertTrue(pdf.rendered.isEmpty())
    }

    @Test
    fun passwordCorruptAndEmptyPdfsGiveProblems() {
        val reader: () -> ImageReader = { throw AssertionError("reader") }
        assertEquals(ReceiptProblem.PASSWORD, problem(run(analyser(reader, { throw SecurityException("password") }), tmp.newFile("p.pdf"))))
        assertEquals(ReceiptProblem.DAMAGED, problem(run(analyser(reader, { throw java.io.IOException("corrupt") }), tmp.newFile("c.pdf"))))
        assertEquals(ReceiptProblem.DAMAGED, problem(run(analyser(reader, { FakePdf(emptyList()) }), tmp.newFile("z.pdf"))))
        assertEquals(ReceiptProblem.DAMAGED, problem(run(analyser({ Reader() }, { FakePdf(listOf(""), failRender = true) }), tmp.newFile("r.pdf"))))
    }

    @Test
    fun imageStillGoesToTheReader() {
        val reader = Reader()
        val outcome = run(analyser({ reader }), tmp.newFile("a.png"))
        assertTrue(outcome is ReceiptOutcome.Read)
        assertEquals(listOf("image/png"), reader.mimes)
    }

    @Test
    fun storeKeepsPdfAndTextAndSweepKeepsReferenced() {
        val store = ReceiptStore(tmp.newFolder("receipts"))
        val pdf = store.import(ByteArrayInputStream("%PDF-1.4".toByteArray()), "pdf")
        val txt = store.import(ByteArrayInputStream(receipt.toByteArray()), "txt")
        val orphan = store.import(ByteArrayInputStream(byteArrayOf(1)), "pdf")
        assertTrue(pdf.endsWith(".pdf") && txt.endsWith(".txt"))
        assertEquals(ReceiptKind.PDF, ReceiptKind.of(store.file(pdf)!!))
        store.sweep(setOf(pdf, txt))
        assertNotNull(store.file(pdf))
        assertNotNull(store.file(txt))
        assertNull(store.file(orphan))
    }

    @Test
    fun oversizedFileIsRefusedAndNothingKept() {
        val dir = tmp.newFolder("big")
        val store = ReceiptStore(dir)
        try {
            store.import(ByteArrayInputStream(ByteArray(100)), "pdf", maxBytes = 10)
            throw AssertionError("expected ImportException")
        } catch (e: dev.pfongkye.ideas.data.ImportException) {
            assertEquals(0, dir.listFiles()!!.size)
        }
    }

    @Test
    fun problemNamesFromOlderRowsStillResolve() {
        // PendingReceipt maps unknown names to OTHER and knows the new ones.
        assertTrue(ReceiptProblem.entries.map { it.name }.containsAll(listOf("PASSWORD", "DAMAGED", "NO_TEXT", "ENCODING", "OTHER")))
    }
}
