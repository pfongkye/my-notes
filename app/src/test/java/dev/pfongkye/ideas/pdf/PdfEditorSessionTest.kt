package dev.pfongkye.ideas.pdf

import dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PdfEditorSessionTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val modern = PdfApiGate(36, { 18 })
    private val old = PdfApiGate(34, { 5 })

    private fun store() = PdfStore(tmp.newFolder("pdf"))

    private fun import(store: PdfStore, formType: PdfFormType = PdfFormType.ACRO_FORM): PdfDocumentMeta =
        store.import(ByteArrayInputStream(FakePdfEngine.MINIMAL_PDF.toByteArray()), "Fiche.pdf") { PdfProbe(2, formType) }

    private fun TestScope.session(
        store: PdfStore,
        meta: PdfDocumentMeta,
        engine: FakePdfEngine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1), FakePdfEngine.field(2, kind = FieldKind.CHECKBOX)))),
        gate: PdfApiGate = modern,
        flatten: suspend (PdfEngine, List<OverlayItem>, File) -> Unit = { _, _, dest -> dest.writeText(FakePdfEngine.MINIMAL_PDF + "flat") },
        openEngine: (File) -> PdfEngine = { FakePdfEngine() },
    ) = PdfEditorSession(meta, store, engine, gate, this, openEngine, flatten = flatten, saveDelayMs = 300)

    @Test
    fun overlayIsWrittenAfterTheDelayAndReadBackByANewSession() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val first = session(store, meta)
        first.overlay.add(TextItem("a", 0, 1f, 2f, 12f, "Marie"))
        first.scheduleSave()
        advanceTimeBy(200)
        runCurrent()
        assertFalse(store.overlay(meta.id).exists())
        advanceTimeBy(150)
        runCurrent()
        assertTrue(store.overlay(meta.id).exists())

        // Process death: a new session reads the file.
        val second = session(store, meta)
        assertEquals(listOf("a"), second.overlay.items.value.map { it.id })
    }

    @Test
    fun dictatedTextBecomesAnItemThatIsSavedAndUndoRemoves() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta)
        val id = dev.pfongkye.ideas.pdf.voice.DictationPlacement.place(
            s.overlay, dev.pfongkye.ideas.pdf.voice.DictationTarget.NewAt(0, 40f, 80f), "03/03/2015", 12f,
        )!!
        s.scheduleSave()
        advanceTimeBy(400)
        runCurrent()
        val written = OverlayJson.decode(store.overlay(meta.id).readText())
        assertEquals(listOf(TextItem(id, 0, 40f, 80f, 12f, "03/03/2015")), written.items)
        assertEquals(PdfEditorSession::class, s::class)
        assertEquals(SavePlan.FLATTEN, s.plan)

        s.overlay.undo()
        s.scheduleSave()
        advanceTimeBy(400)
        runCurrent()
        assertTrue(s.overlay.items.value.isEmpty())
        assertTrue(OverlayJson.decode(store.overlay(meta.id).readText()).items.isEmpty())
    }

    @Test
    fun manyChangesWriteOnce() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta)
        for (i in 1..5) {
            s.overlay.add(TextItem("t$i", 0, 0f, 0f, 12f, "x"))
            s.scheduleSave()
            advanceTimeBy(100)
        }
        advanceTimeBy(500)
        runCurrent()
        val written = OverlayJson.decode(store.overlay(meta.id).readText())
        assertEquals(5, written.items.size)
    }

    @Test
    fun flushWritesAtOnce() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta)
        s.overlay.add(MarkItem("m", 0, 0f, 0f, 14f, MarkKind.TICK))
        s.flush()
        assertEquals(1, OverlayJson.decode(store.overlay(meta.id).readText()).items.size)
    }

    @Test
    fun formEditsAreRememberedAndReplayed() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val engine1 = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1), FakePdfEngine.field(2, kind = FieldKind.CHECKBOX))))
        val s = session(store, meta, engine1)
        val f1 = s.fields(0).first { it.index == 1 }
        val f2 = s.fields(0).first { it.index == 2 }
        assertTrue(s.applyField(f1, FormChange.SetText("Dupont")))
        assertTrue(s.applyField(f1, FormChange.SetText("Durand")))
        assertTrue(s.applyField(f2, FormChange.Toggle))
        assertEquals(3, s.pageVersion.value[0])
        s.flush()

        val engine2 = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1), FakePdfEngine.field(2, kind = FieldKind.CHECKBOX))))
        val restored = session(store, meta, engine2)
        restored.restore()
        // The older text of the same field was replaced, so replay is two edits.
        assertEquals(listOf(Triple(0, 1, FormChange.SetText("Durand")), Triple(0, 2, FormChange.Toggle)), engine2.applied)
        assertTrue(restored.formDirty)
    }

    @Test
    fun readOnlyAndUnsupportedFieldsAreRefused() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta)
        assertFalse(s.applyField(FakePdfEngine.field(9, readOnly = true), FormChange.SetText("x")))
        assertFalse(s.applyField(FakePdfEngine.field(9, kind = FieldKind.UNSUPPORTED), FormChange.Toggle))
        assertFalse(s.formDirty)
    }

    @Test
    fun anEngineRefusalIsNotRemembered() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta, FakePdfEngine(accept = false))
        assertFalse(s.applyField(FakePdfEngine.field(1), FormChange.SetText("x")))
        assertFalse(s.formDirty)
    }

    @Test
    fun supportFollowsGateAndFormType() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        assertEquals(FormSupport.FIELDS, session(store, meta).support)
        assertEquals(FormSupport.DEVICE_TOO_OLD, session(store, meta, gate = old).support)
        assertEquals(FormSupport.XFA, session(store, meta, FakePdfEngine(formType = PdfFormType.XFA)).support)
        assertEquals(FormSupport.NO_FORM, session(store, meta, FakePdfEngine(formType = PdfFormType.NONE)).support)
        // Without field support the engine is never asked for fields.
        assertTrue(session(store, meta, gate = old).fields(0).isEmpty())
    }

    @Test
    fun savePlansPickTheRightPath() = runTest(StandardTestDispatcher()) {
        assertEquals(SavePlan.COPY_ORIGINAL, SavePlan.decide(formDirty = false, hasOverlay = false))
        assertEquals(SavePlan.FORM_ONLY, SavePlan.decide(formDirty = true, hasOverlay = false))
        assertEquals(SavePlan.FLATTEN, SavePlan.decide(formDirty = false, hasOverlay = true))
        assertEquals(SavePlan.FORM_THEN_FLATTEN, SavePlan.decide(formDirty = true, hasOverlay = true))
    }

    @Test
    fun saveCopyOfAnUntouchedDocumentCopiesTheOriginal() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val s = session(store, meta)
        val out = s.saveCopy()
        assertEquals(store.filled(meta.id), out)
        assertEquals(store.original(meta.id).readText(), out.readText())
        assertTrue(store.get(meta.id)!!.filled)
    }

    @Test
    fun formOnlyUsesTheEngineWriteAndLeavesTheOriginal() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val originalBefore = store.original(meta.id).readBytes()
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1))))
        val s = session(store, meta, engine)
        s.applyField(s.fields(0).first(), FormChange.SetText("x"))
        val out = s.saveCopy()
        assertEquals(1, engine.formWrites)
        assertTrue(out.readText().endsWith("form"))
        assertTrue(originalBefore.contentEquals(store.original(meta.id).readBytes()))
        assertFalse(File(out.parentFile, "form.tmp").exists())
        assertFalse(File(out.parentFile, "filled.tmp").exists())
    }

    @Test
    fun flatItemsUseTheFlattenerWithAllItems() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        var seen: List<OverlayItem> = emptyList()
        val s = session(store, meta, flatten = { _, items, dest -> seen = items; dest.writeText(FakePdfEngine.MINIMAL_PDF) })
        s.overlay.add(TextItem("a", 0, 1f, 2f, 12f, "Marie"))
        s.overlay.add(MarkItem("b", 1, 1f, 2f, 14f, MarkKind.TICK))
        s.saveCopy()
        assertEquals(listOf("a", "b"), seen.map { it.id })
        assertTrue(store.overlay(meta.id).exists())
    }

    @Test
    fun formThenFlattenFlattensTheWrittenFormFile() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1))))
        val opened = mutableListOf<String>()
        val s = session(
            store, meta, engine,
            flatten = { source, _, dest -> dest.writeText(FakePdfEngine.MINIMAL_PDF + "flat"); assertTrue(source is FakePdfEngine) },
            openEngine = { file -> opened += file.readText().takeLast(4); FakePdfEngine() },
        )
        s.applyField(s.fields(0).first(), FormChange.SetText("x"))
        s.overlay.add(TextItem("a", 0, 1f, 2f, 12f, "Marie"))
        s.saveCopy()
        assertEquals(listOf("form"), opened)
        assertEquals(1, engine.formWrites)
    }

    @Test
    fun anIncompleteOutputNeverReplacesTheEarlierCopy() = runTest(StandardTestDispatcher()) {
        val store = store()
        val meta = import(store)
        var broken = false
        val s = session(store, meta, flatten = { _, _, dest ->
            dest.writeText(if (broken) "%PDF-1.4 truncated" else FakePdfEngine.MINIMAL_PDF + "good")
        })
        s.overlay.add(TextItem("a", 0, 1f, 2f, 12f, "Marie"))
        s.saveCopy()
        broken = true
        try {
            s.saveCopy()
            fail()
        } catch (e: IllegalStateException) {
            // expected
        }
        assertTrue(store.filled(meta.id).readText().endsWith("good"))
        assertFalse(File(store.filled(meta.id).parentFile, "filled.tmp").exists())
    }

    @Test
    fun structureCheckSpotsTruncatedFiles() {
        val good = tmp.newFile("g.pdf").apply { writeText(FakePdfEngine.MINIMAL_PDF) }
        assertTrue(PdfStructureCheck.problems(good).isEmpty())
        val noEnd = tmp.newFile("n.pdf").apply { writeText("%PDF-1.4\n" + "x".repeat(100)) }
        assertEquals(listOf("no end marker", "no startxref"), PdfStructureCheck.problems(noEnd))
        val notPdf = tmp.newFile("p.pdf").apply { writeText("hello world, this is not a pdf at all\n%%EOF startxref") }
        assertEquals(listOf("no header"), PdfStructureCheck.problems(notPdf))
        assertEquals(listOf("empty"), PdfStructureCheck.problems(File(tmp.root, "missing.pdf")))
    }
}
