package dev.pfongkye.ideas.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SignatureTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val drawing = NormalizedSignature(3f, listOf(listOf(0.1f, 0.5f, 0.5f, 0.2f, 0.9f, 0.6f)))

    // Single transform from pad units to stored points

    @Test
    fun normalizeFillsTheUnitBoxWithAMarginAndKeepsTheAspectRatio() {
        // 200 x 100 dp of ink.
        val result = SignatureGeometry.normalize(listOf(listOf(Pt(10f, 20f), Pt(210f, 120f))))!!
        val xs = result.strokes[0].filterIndexed { i, _ -> i % 2 == 0 }
        val ys = result.strokes[0].filterIndexed { i, _ -> i % 2 == 1 }
        assertTrue(xs.all { it in 0f..1f } && ys.all { it in 0f..1f })
        // Margin is 4 percent of the longest side (8 dp), so the box is 216 x 116 dp.
        assertEquals(216f / 116f, result.aspect, 0.001f)
        assertEquals(8f / 216f, xs[0], 0.001f)
        assertEquals(1f - 8f / 216f, xs[1], 0.001f)
        assertEquals(8f / 116f, ys[0], 0.001f)
    }

    @Test
    fun normalizeDoesNotDependOnWhereOrHowBigTheInkWasDrawn() {
        val a = SignatureGeometry.normalize(listOf(listOf(Pt(0f, 0f), Pt(50f, 20f), Pt(100f, 10f))))!!
        // Same drawing, shifted and at twice the scale (a bigger pad, or another screen density expressed in dp).
        val b = SignatureGeometry.normalize(listOf(listOf(Pt(300f, 40f), Pt(400f, 80f), Pt(500f, 60f))))!!
        assertEquals(a.aspect, b.aspect, 0.001f)
        a.strokes[0].zip(b.strokes[0]).forEach { (p, q) -> assertEquals(p, q, 0.001f) }
    }

    @Test
    fun normalizeKeepsADotAndAFlatLineInsideUsableProportions() {
        val dot = SignatureGeometry.normalize(listOf(listOf(Pt(5f, 5f))))!!
        assertTrue(dot.aspect in SignatureGeometry.MIN_ASPECT..SignatureGeometry.MAX_ASPECT)
        assertEquals(0.5f, dot.strokes[0][0], 0.001f)
        val flat = SignatureGeometry.normalize(listOf(listOf(Pt(0f, 100f), Pt(1000f, 100f))))!!
        assertTrue(flat.aspect <= SignatureGeometry.MAX_ASPECT)
        assertTrue(flat.strokes[0].all { it in 0f..1f })
        assertNull(SignatureGeometry.normalize(emptyList()))
        assertNull(SignatureGeometry.normalize(listOf(emptyList())))
    }

    // Placement and resizing

    private val item = SignatureItem("s", 0, 100f, 100f, 100f, "sig", "Signature", 2f)

    @Test
    fun handleDragKeepsTheAspectRatio() {
        // A diagonal drag that follows the ratio (10 across, 5 down on a 2:1 signature) is worth 10 points of width.
        assertEquals(110f, SignatureGeometry.widthAfterHandleDrag(100f, 2f, 10f, 5f), 0.001f)
        // Moving down by 10 points on a 2:1 signature is worth 20 points of width.
        assertEquals(110f, SignatureGeometry.widthAfterHandleDrag(100f, 2f, 0f, 10f), 0.001f)
        assertEquals(SignatureGeometry.MIN_WIDTH, SignatureGeometry.widthAfterHandleDrag(100f, 2f, -500f, -500f), 0f)
        assertEquals(SignatureGeometry.MAX_WIDTH, SignatureGeometry.widthAfterHandleDrag(100f, 2f, 900f, 900f), 0f)
        val resized = SignatureGeometry.resizedFromCorner(item, 150f)
        assertEquals(item.x, resized.x, 0f)
        assertEquals(item.aspect, resized.aspect, 0f)
    }

    @Test
    fun pinchScalesAboutTheCenter() {
        val scaled = SignatureGeometry.scaledAboutCenter(item, 1.5f)
        assertEquals(150f, scaled.size, 0.001f)
        val before = OverlayPainter.bounds(item)
        val after = OverlayPainter.bounds(scaled)
        assertEquals((before.left + before.right) / 2, (after.left + after.right) / 2, 0.001f)
        assertEquals((before.top + before.bottom) / 2, (after.top + after.bottom) / 2, 0.001f)
        assertEquals(after.width / after.height, 2f, 0.001f)
        assertEquals(item, SignatureGeometry.scaledAboutCenter(item, Float.NaN))
    }

    @Test
    fun placementIsCenteredOnTheTapAndKeptOnThePage() {
        val page = PageSize(595f, 842f)
        assertEquals(Pt(230f, 380f), SignatureGeometry.place(300f, 400f, 140f, 40f, page))
        assertEquals(Pt(0f, 0f), SignatureGeometry.place(5f, 5f, 140f, 40f, page))
        assertEquals(Pt(595f - 140f, 842f - 40f), SignatureGeometry.place(590f, 840f, 140f, 40f, page))
    }

    @Test
    fun handleHitUsesTheBottomRightCorner() {
        // Corner at (200, 150). At 1 px per point and density 1, the radius is 24 points.
        assertTrue(SignatureGeometry.hitsHandle(item, 205f, 155f, 1f, 1f))
        assertFalse(SignatureGeometry.hitsHandle(item, 100f, 100f, 1f, 1f))
        assertFalse(SignatureGeometry.hitsHandle(item, 260f, 150f, 1f, 1f))
    }

    @Test
    fun suggestedNamesGoFromSignatureToInitialsToNumbers() {
        val names = listOf("Signature", "Paraphe")
        assertEquals("Signature", SignatureGeometry.suggestName(emptyList(), names))
        assertEquals("Paraphe", SignatureGeometry.suggestName(listOf("Signature"), names))
        assertEquals("Signature 2", SignatureGeometry.suggestName(listOf("signature", "Paraphe"), names))
        assertEquals("Signature 3", SignatureGeometry.suggestName(listOf("Signature", "Paraphe", "Signature 2"), names))
    }

    // Storage

    @Test
    fun storeKeepsSignaturesInItsOwnFolderAndSupportsCrud() {
        val root = File(tmp.root, SignatureStore.FOLDER)
        var now = 1000L
        val store = SignatureStore(root) { now++ }
        assertTrue(store.list().isEmpty())
        val a = store.add("  Marie  ", drawing)
        val b = store.add("Paraphe", drawing)
        assertEquals(listOf("Marie", "Paraphe"), store.list().map { it.name })
        assertEquals(drawing.strokes, store.get(a.id)!!.strokes)
        assertEquals(3f, store.get(a.id)!!.aspect, 0f)
        assertTrue(File(root, "${a.id}.json").isFile)
        assertEquals("pdf-signatures", root.name)
        assertEquals("Maman", store.rename(a.id, "Maman")!!.name)
        assertEquals("Maman", store.get(a.id)!!.name)
        assertEquals("Signature", store.rename(a.id, "   ")!!.name)
        assertNull(store.rename("nope", "x"))
        assertTrue(store.delete(b.id))
        assertNull(store.get(b.id))
        assertEquals(listOf(a.id), store.list().map { it.id })
        // No temporary file is left behind.
        assertTrue(root.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test
    fun storeRefusesIdsThatLeaveItsFolderAndSkipsDamagedFiles() {
        val root = File(tmp.root, "sigs")
        val store = SignatureStore(root)
        val a = store.add("A", drawing)
        File(tmp.root, "secret.json").writeText("{}")
        assertNull(store.get("../secret"))
        assertFalse(store.delete("../secret"))
        assertTrue(File(tmp.root, "secret.json").exists())
        File(root, "broken.json").writeText("not json")
        assertEquals(listOf(a.id), store.list().map { it.id })
    }

    // The overlay file never holds the strokes

    @Test
    fun overlayJsonHoldsTheSignatureIdAndNoPoints() {
        val file = OverlayFile(listOf(item.copy(ink = SignatureInk.BLUE)))
        val text = OverlayJson.encode(file)
        assertTrue(text.contains("\"signature\""))
        assertTrue(text.contains("\"signatureId\""))
        assertFalse(text.contains("strokes"))
        assertEquals(file, OverlayJson.decode(text))
    }

    @Test
    fun oldOverlayFilesStillLoad() {
        val old = """{"items":[{"type":"text","id":"a","page":0,"x":1.0,"y":2.0,"size":9.0,"text":"Marie"},{"type":"mark","id":"b","page":0,"x":1.0,"y":2.0,"size":14.0,"kind":"TICK"}],"formEdits":[]}"""
        assertEquals(2, OverlayJson.decode(old).items.size)
    }

    // Painting

    private fun paintOnTransparent(items: List<OverlayItem>, source: SignatureSource): Bitmap {
        val bitmap = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888)
        OverlayPainter.draw(Canvas(bitmap), items, scale = 1f, signatures = source)
        return bitmap
    }

    @Test
    fun signatureIsDrawnOnATransparentBackground() {
        val signature = Signature("sig", "Signature", 2f, listOf(listOf(0.1f, 0.5f, 0.9f, 0.5f)))
        val placed = item.copy(x = 50f, y = 50f, size = 200f, ink = SignatureInk.BLUE)
        val bitmap = paintOnTransparent(listOf(placed), { signature })
        // The line runs at the vertical middle of the box (y = 50 + 50 = 100), from x = 70 to x = 230.
        val onLine = bitmap.getPixel(150, 100)
        assertTrue("ink is painted", (onLine ushr 24) > 200)
        assertEquals(SignatureInk.BLUE.argb and 0x00FFFFFF, onLine and 0x00FFFFFF)
        // Inside the box but away from the ink, the pixel stays fully transparent, so printed text shows through.
        assertEquals(0, bitmap.getPixel(150, 70) ushr 24)
        assertEquals(0, bitmap.getPixel(10, 10) ushr 24)
    }

    @Test
    fun missingSignatureShowsAPlaceholderInThePreview() {
        val bitmap = paintOnTransparent(listOf(item.copy(x = 50f, y = 50f, size = 100f)), SignatureSource.None)
        var painted = 0
        for (x in 40..160) for (y in 40..110) if (bitmap.getPixel(x, y) ushr 24 > 0) painted++
        assertTrue(painted > 20)
    }

    @Test
    fun signaturePaintMatchesAtTheFlattenScale() {
        // The export draws with scale = output points / page points, the preview with pixels per point: same code, same shape.
        val signature = Signature("sig", "Signature", 2f, listOf(listOf(0.1f, 0.5f, 0.9f, 0.5f)))
        val small = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888)
        val big = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        val placed = item.copy(x = 0f, y = 0f, size = 100f)
        OverlayPainter.draw(Canvas(small), listOf(placed), 1f, signatures = { signature })
        OverlayPainter.draw(Canvas(big), listOf(placed), 2f, signatures = { signature })
        // The line is centered on a pixel edge at scale 1, so the two rows around it share the coverage.
        assertTrue(maxOf(small.getPixel(50, 24), small.getPixel(50, 25)) ushr 24 > 100)
        assertTrue(maxOf(big.getPixel(100, 49), big.getPixel(100, 50)) ushr 24 > 100)
        assertEquals(0, big.getPixel(100, 10) ushr 24)
    }

    // Export

    private fun TestScope.session(store: PdfStore, meta: PdfDocumentMeta, signatures: SignatureSource, onFlatten: (SignatureSource) -> Unit = {}) =
        PdfEditorSession(
            meta, store, FakePdfEngine(), PdfApiGate(36, { 18 }), this, { FakePdfEngine() },
            signatures = signatures,
            flatten = { _, _, dest -> dest.writeText(FakePdfEngine.MINIMAL_PDF + "flat"); onFlatten(signatures) },
        )

    @Test
    fun saveCopyNamesAMissingSignatureAndWritesNothing() = runTest(StandardTestDispatcher()) {
        val store = PdfStore(tmp.newFolder("pdf"))
        val meta = store.import(ByteArrayInputStream(FakePdfEngine.MINIMAL_PDF.toByteArray()), "Fiche.pdf") { PdfProbe(2, PdfFormType.NONE) }
        var flattened = false
        val s = session(store, meta, SignatureSource.None) { flattened = true }
        s.overlay.add(item.copy(label = "Paraphe"))
        try {
            s.saveCopy()
            fail("expected an error")
        } catch (e: MissingSignatureException) {
            assertEquals(listOf("Paraphe"), e.names)
        }
        assertFalse(flattened)
        assertFalse(store.filled(meta.id).exists())
    }

    @Test
    fun saveCopyFlattensWhenTheSignatureIsStored() = runTest(StandardTestDispatcher()) {
        val sigs = SignatureStore(File(tmp.root, "sigs"))
        val saved = sigs.add("Signature", drawing)
        val store = PdfStore(tmp.newFolder("pdf"))
        val meta = store.import(ByteArrayInputStream(FakePdfEngine.MINIMAL_PDF.toByteArray()), "Fiche.pdf") { PdfProbe(2, PdfFormType.NONE) }
        val s = session(store, meta, sigs)
        s.overlay.add(item.copy(signatureId = saved.id))
        assertNotNull(s.saveCopy())
        assertTrue(store.filled(meta.id).exists())
    }

    // Export wiring: the real flattener and the real default flatten of the session

    @Test
    fun theFlattenerRefusesAMissingSignatureInsteadOfDrawingThePlaceholder() = runTest(StandardTestDispatcher()) {
        val canvas = Canvas(Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888))
        try {
            PdfFlattener.drawPage(FakePdfEngine(pageCount = 1), 0, listOf(item.copy(page = 0, label = "Paraphe")), canvas, 20, SignatureSource.None)
            fail("expected an error")
        } catch (e: MissingSignatureException) {
            assertEquals(listOf("Paraphe"), e.names)
        }
    }

    @Test
    fun theFlattenerDrawsAStoredSignatureOnThePage() = runTest(StandardTestDispatcher()) {
        val sigs = SignatureStore(File(tmp.root, "sigs"))
        val saved = sigs.add("Signature", drawing)
        val page = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888)
        PdfFlattener.drawPage(FakePdfEngine(pageCount = 1), 0, listOf(item.copy(page = 0, signatureId = saved.id)), Canvas(page), 20, sigs)
        var inked = 0
        for (x in 100 until 200) for (y in 100 until 160) if (page.getPixel(x, y) ushr 24 != 0) inked++
        assertTrue("ink drawn in the signature box", inked > 0)
    }

    @Test
    fun strictDrawingThrowsForAMissingSignatureAndPreviewDoesNot() {
        val canvas = Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888))
        OverlayPainter.draw(canvas, listOf(item), 1f)
        try {
            OverlayPainter.draw(canvas, listOf(item), 1f, strict = true)
            fail("expected an error")
        } catch (e: MissingSignatureException) {
            assertEquals(listOf(item.label), e.names)
        }
    }

    @Test
    fun theSessionExportPassesItsSignaturesToTheFlattener() = runTest(StandardTestDispatcher()) {
        val sigs = SignatureStore(File(tmp.root, "sigs"))
        val saved = sigs.add("Signature", drawing)
        val store = PdfStore(tmp.newFolder("pdf"))
        val meta = store.import(ByteArrayInputStream(FakePdfEngine.MINIMAL_PDF.toByteArray()), "Fiche.pdf") { PdfProbe(1, PdfFormType.NONE) }
        var given: SignatureSource? = null
        // No flatten override: the default one is under test.
        val s = PdfEditorSession(
            meta, store, FakePdfEngine(pageCount = 1), PdfApiGate(36, { 18 }), this, { FakePdfEngine(pageCount = 1) }, signatures = sigs,
            flattener = { _, _, dest, source -> given = source; dest.writeText(FakePdfEngine.MINIMAL_PDF + "flat") },
        )
        s.overlay.add(item.copy(page = 0, signatureId = saved.id))
        s.saveCopy()
        assertTrue("the export got the stored signatures", given === sigs)
    }
}
