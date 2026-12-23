package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.Provider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class ReceiptAnalyserTest {
    @get:Rule val tmp = TemporaryFolder()
    private val today = LocalDate.of(2026, 12, 23)
    private val text = "Monoprix\nTOTAL TTC 12,30\n22/12/2026"

    private class Reader(val answer: () -> ImageContent) : ImageReader {
        var calls = 0
        var lastMime: String? = null
        var lastLang: String? = null
        override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
            calls++
            lastMime = mimeType
            lastLang = lang
            return answer()
        }
    }

    private fun content(t: String) = ImageContent(t, null, "test", "m")
    private fun file(name: String = "r.png") = tmp.newFile(name)

    @Test
    fun readsTextAndParsesIt() = runBlocking {
        val reader = Reader { content(text) }
        val outcome = ReceiptAnalyser({ reader }, { "fr" }).analyse(file(), today, emptyList(), 2)
        val draft = (outcome as ReceiptOutcome.Read).draft
        assertEquals(1230L, draft.amountMinor)
        assertEquals("Monoprix", draft.title)
        assertEquals("image/png", reader.lastMime)
        assertEquals("fr", reader.lastLang)
    }

    @Test
    fun invalidOutputIsRetriedOnce() = runBlocking {
        var n = 0
        val reader = Reader { if (n++ == 0) throw AiException.InvalidOutput("bad") else content(text) }
        val outcome = ReceiptAnalyser({ reader }, { null }).analyse(file("a.jpg"), today, emptyList(), 2)
        assertTrue(outcome is ReceiptOutcome.Read)
        assertEquals(2, reader.calls)
    }

    @Test
    fun failuresMapToProblems() = runBlocking {
        fun problem(e: Exception): ReceiptProblem {
            val reader = Reader { throw e }
            val outcome = runBlocking { ReceiptAnalyser({ reader }, { null }).analyse(file("${System.nanoTime()}.jpg"), today, emptyList(), 2) }
            return (outcome as ReceiptOutcome.Failed).problem
        }
        assertEquals(ReceiptProblem.NO_KEY, problem(AiException.MissingApiKey(Provider.GEMINI)))
        assertEquals(ReceiptProblem.BLOCKED, problem(AiException.CloudBlocked("on-device only")))
        assertEquals(ReceiptProblem.NO_MODEL, problem(AiException.ModelNotInstalled(Capability.IMAGE_READING)))
        assertEquals(ReceiptProblem.NETWORK, problem(AiException.Network(RuntimeException())))
        assertEquals(ReceiptProblem.NO_KEY, problem(AiException.Http(401, false)))
        assertEquals(ReceiptProblem.TOO_LARGE, problem(AiException.FileTooLarge()))
        assertEquals(ReceiptProblem.UNSUPPORTED, problem(AiException.UnsupportedFile("image/heic")))
        assertEquals(ReceiptProblem.OTHER, problem(IllegalStateException("boom")))
    }

    @Test
    fun mimeFollowsTheExtension() {
        assertEquals("image/jpeg", ReceiptAnalyser.mimeOf(File("a.jpg")))
        assertEquals("image/webp", ReceiptAnalyser.mimeOf(File("a.WEBP")))
        assertEquals("image/heic", ReceiptAnalyser.mimeOf(File("a.heic")))
    }
}
