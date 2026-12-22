package dev.pfongkye.ideas.pdf

import dev.pfongkye.ideas.data.ImportException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream

class PdfStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private var clock = 1_000L
    private fun store() = PdfStore(tmp.newFolder("pdf"), clock = { clock++ })
    private val pdfBytes = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\n%%EOF\n".toByteArray()
    private val probe: (java.io.File) -> PdfProbe = { PdfProbe(3, PdfFormType.ACRO_FORM) }

    @Test
    fun importCopiesAndRecordsMeta() {
        val store = store()
        val meta = store.import(ByteArrayInputStream(pdfBytes), "Inscription.pdf", probe)
        assertEquals("Inscription", meta.name)
        assertEquals(3, meta.pageCount)
        assertEquals(PdfFormType.ACRO_FORM, meta.formType)
        assertTrue(store.original(meta.id).readBytes().contentEquals(pdfBytes))
        assertEquals(meta, store.get(meta.id))
        assertEquals(listOf(meta), store.list())
    }

    @Test
    fun listIsMostRecentFirstAndTouchReorders() {
        val store = store()
        val a = store.import(ByteArrayInputStream(pdfBytes), "a.pdf", probe)
        val b = store.import(ByteArrayInputStream(pdfBytes), "b.pdf", probe)
        assertEquals(listOf(b.id, a.id), store.list().map { it.id })
        store.markFilled(a.id)
        assertEquals(listOf(a.id, b.id), store.list().map { it.id })
        assertTrue(store.get(a.id)!!.filled)
        assertFalse(store.get(b.id)!!.filled)
    }

    @Test
    fun notAPdfIsRefusedAndLeavesNothing() {
        val store = store()
        try {
            store.import(ByteArrayInputStream("hello".toByteArray()), "x.pdf", probe)
            fail()
        } catch (e: ImportException) {
            // expected
        }
        assertTrue(store.list().isEmpty())
        assertEquals(0L, store.sizeBytes())
    }

    @Test
    fun unreadablePdfIsRefusedAndLeavesNothing() {
        val store = store()
        try {
            store.import(ByteArrayInputStream(pdfBytes), "x.pdf") { throw SecurityException("password") }
            fail()
        } catch (e: ImportException) {
            // expected
        }
        assertEquals(0L, store.sizeBytes())
        assertTrue(store.list().isEmpty())
    }

    @Test
    fun deleteRemovesOneDocumentWithItsFiles() {
        val store = store()
        val a = store.import(ByteArrayInputStream(pdfBytes), "a.pdf", probe)
        val b = store.import(ByteArrayInputStream(pdfBytes), "b.pdf", probe)
        store.filled(a.id).writeText("filled")
        store.overlay(a.id).writeText("{}")
        store.delete(a.id)
        assertNull(store.get(a.id))
        assertFalse(store.original(a.id).exists())
        assertNotNull(store.get(b.id))
    }

    @Test
    fun deleteAllReportsBytesFreed() {
        val store = store()
        val a = store.import(ByteArrayInputStream(pdfBytes), "a.pdf", probe)
        store.import(ByteArrayInputStream(pdfBytes), "b.pdf", probe)
        store.filled(a.id).writeBytes(ByteArray(500))
        val before = store.sizeBytes()
        assertTrue(before >= 2 * pdfBytes.size + 500)
        assertEquals(before, store.deleteAll())
        assertEquals(0L, store.sizeBytes())
        assertTrue(store.list().isEmpty())
        assertEquals(0L, store.deleteAll())
    }

    @Test
    fun badIdsCannotEscapeTheFolder() {
        val store = store()
        try {
            store.original("../x")
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun displayNameStripsExtensionAndPath() {
        assertEquals("Fiche sanitaire", PdfStore.displayName("Fiche sanitaire.PDF"))
        assertEquals("a", PdfStore.displayName("dir/a.pdf"))
        assertEquals("PDF", PdfStore.displayName(".pdf"))
        assertEquals("PDF", PdfStore.displayName(null))
    }
}
