package dev.pfongkye.ideas.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormWidgetInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class FlattenAndPaintTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun flattenPageMathAtDefaultDpi() {
        // A4 is 595 x 842 points. At 150 dpi that is 1240 px wide.
        assertEquals(1240, PdfFlattener.renderWidthPx(595f))
        assertEquals(595 to 842, PdfFlattener.outputPageSize(PageSize(595.2f, 841.8f)))
        assertEquals(1, PdfFlattener.renderWidthPx(0.1f))
        assertEquals(300, PdfFlattener.renderWidthPx(144f, dpi = 150))
    }

    @Test
    fun textBoundsGrowWithSizeAndLines() {
        val small = OverlayPainter.bounds(TextItem("a", 0, 10f, 20f, 10f, "Marie"))
        val big = OverlayPainter.bounds(TextItem("a", 0, 10f, 20f, 20f, "Marie"))
        val two = OverlayPainter.bounds(TextItem("a", 0, 10f, 20f, 10f, "Marie\nDupont"))
        assertEquals(10f, small.left, 0f)
        assertEquals(20f, small.top, 0f)
        assertTrue(big.width > small.width && big.height > small.height)
        assertEquals(small.height * 2, two.height, 0.01f)
    }

    @Test
    fun hitFindsTheTopmostItemOnThePageWithinSlop() {
        val under = TextItem("under", 0, 10f, 10f, 20f, "Marie Dupont")
        val over = MarkItem("over", 0, 15f, 12f, 14f, MarkKind.TICK)
        val other = MarkItem("other", 1, 15f, 12f, 14f, MarkKind.TICK)
        val items = listOf(under, over, other)
        assertEquals("over", OverlayPainter.hit(items, 0, 20f, 18f)?.id)
        assertEquals("other", OverlayPainter.hit(items, 1, 20f, 18f)?.id)
        assertEquals("under", OverlayPainter.hit(items, 0, 70f, 20f)?.id)
        assertNull(OverlayPainter.hit(items, 0, 400f, 400f))
        // Just outside the mark but inside the slop.
        assertNotNull(OverlayPainter.hit(listOf(over), 0, 15f - 6f, 12f))
        assertNull(OverlayPainter.hit(listOf(over), 0, 15f - 30f, 12f))
    }

    @Test
    fun paintingDrawsOnlyWhereItemsAre() {
        val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFFFFFFF.toInt()) }
        OverlayPainter.draw(Canvas(bitmap), listOf(MarkItem("m", 0, 10f, 10f, 40f, MarkKind.CROSS)), scale = 1f)
        // The middle of the cross is inked, the far corner is still white.
        assertTrue(bitmap.getPixel(30, 30) != 0xFFFFFFFF.toInt())
        assertEquals(0xFFFFFFFF.toInt(), bitmap.getPixel(190, 90))
    }

    @Test
    fun widgetTypesMapToFieldKinds() {
        assertEquals(FieldKind.TEXT, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_TEXTFIELD, editableText = true))
        assertEquals(FieldKind.UNSUPPORTED, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_TEXTFIELD, editableText = false))
        assertEquals(FieldKind.CHECKBOX, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_CHECKBOX, false))
        assertEquals(FieldKind.RADIO, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_RADIOBUTTON, false))
        assertEquals(FieldKind.CHOICE, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_COMBOBOX, false))
        assertEquals(FieldKind.CHOICE, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_LISTBOX, false))
        assertEquals(FieldKind.UNSUPPORTED, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_SIGNATURE, false))
        assertEquals(FieldKind.UNSUPPORTED, FormWidgetMapping.kind(FormWidgetInfo.WIDGET_TYPE_PUSHBUTTON, false))
        assertTrue(FormWidgetMapping.isChecked("true"))
        assertFalse(FormWidgetMapping.isChecked("false"))
        assertFalse(FormWidgetMapping.isChecked(null))
    }

    @Test
    fun sniffFindsFormMarkers() {
        val none = tmp.newFile("n.pdf").apply { writeText("%PDF-1.4 plain") }
        val acro = tmp.newFile("a.pdf").apply { writeText("%PDF-1.4 << /AcroForm 5 0 R >>") }
        val xfa = tmp.newFile("x.pdf").apply { writeText("%PDF-1.7 << /AcroForm << /XFA 7 0 R >> >>") }
        assertEquals(PdfFormType.NONE, FormSniffer.sniff(none))
        assertEquals(PdfFormType.ACRO_FORM, FormSniffer.sniff(acro))
        assertEquals(PdfFormType.XFA, FormSniffer.sniff(xfa))
    }

    @Test
    fun shareIntentGivesReadAccessToACacheCopyOnly() {
        val context = RuntimeEnvironment.getApplication()
        val filled = tmp.newFile("filled.pdf").apply { writeText(FakePdfEngine.MINIMAL_PDF) }
        val shared = PdfSharing.prepare(context, filled, "Fiche / santé:2026")
        assertEquals("Fiche _ santé_2026.pdf", shared.name)
        assertTrue(shared.path.startsWith(context.cacheDir.path))
        val intent = PdfSharing.sendIntent(context, shared)
        assertEquals(android.content.Intent.ACTION_SEND, intent.action)
        assertEquals("application/pdf", intent.type)
        assertTrue(intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        val uri = intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java)!!
        assertEquals(context.packageName + ".fileprovider", uri.authority)
        PdfSharing.clear(context)
        assertFalse(shared.exists())
    }
}
