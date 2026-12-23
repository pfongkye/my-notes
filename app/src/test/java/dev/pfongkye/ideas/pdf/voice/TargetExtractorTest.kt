package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.FakePdfEngine
import dev.pfongkye.ideas.pdf.FieldKind
import dev.pfongkye.ideas.pdf.FieldOption
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.PageGeometry
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.PageSize
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures shaped like the "Fiche sanitaire de liaison" of the Pessac holiday centres. */
class TargetExtractorTest {
    private val size = PageSize(595f, 842f)
    private val charWidth = 6f
    private val height = 10f

    /** A run at ([x], [y] top) with one box per character. */
    private fun perChar(text: String, x: Float, y: Float) =
        TextRun(text, text.indices.map { PageRect(x + it * charWidth, y, x + (it + 1) * charWidth, y + height) })

    /** The same text with one box for the whole run. */
    private fun perRun(text: String, x: Float, y: Float) =
        TextRun(text, listOf(PageRect(x, y, x + text.length * charWidth, y + height)))

    private fun noBounds(text: String) = TextRun(text)

    private data class Spec(val text: String, val x: Float, val y: Float)

    private val pessac = listOf(
        Spec("NOM :", 40f, 100f),
        Spec("PRÉNOM :", 300f, 100f),
        Spec("DATE DE NAISSANCE :", 40f, 130f),
        Spec("GARÇON □ FILLE □", 300f, 130f),
        Spec("RÉGIME SÉCURITÉ SOCIALE : GÉNÉRAL □ MARITIME □ MSA □ AUTRES □", 40f, 160f),
        Spec("ADRESSE :", 40f, 190f),
        Spec("Tél.domicile :", 40f, 220f),
        Spec("Courriel :", 300f, 220f),
        Spec("Je soussigné, responsable légal de l'enfant, déclare exacts les renseignements portés sur cette fiche :", 40f, 300f),
    )

    private fun input(runs: List<TextRun>, fields: List<FormField> = emptyList()) =
        TargetExtractor.PageInput(0, size, fields, runs)

    private fun targets(runs: List<TextRun>) = TargetExtractor.forPage(input(runs))

    private fun List<FillTarget>.byLabel(label: String) = first { it.label == label }

    @Test
    fun pessacLabelsAndGroupsFromPerCharacterBounds() {
        val t = targets(pessac.map { perChar(it.text, it.x, it.y) })
        assertEquals(
            listOf(
                "NOM", "PRÉNOM", "DATE DE NAISSANCE", "GARÇON / FILLE", "RÉGIME SÉCURITÉ SOCIALE",
                "ADRESSE", "Tél.domicile", "Courriel",
            ),
            t.map { it.label },
        )
        assertEquals(listOf("p1t1", "p1t2", "p1t3", "p1t4", "p1t5", "p1t6", "p1t7", "p1t8"), t.map { it.id })
        assertTrue(t.all { it.source == TargetSource.TEXT_LAYER })
        assertEquals(listOf("GARÇON", "FILLE"), t.byLabel("GARÇON / FILLE").options.map { it.label })
        assertEquals(listOf("GÉNÉRAL", "MARITIME", "MSA", "AUTRES"), t.byLabel("RÉGIME SÉCURITÉ SOCIALE").options.map { it.label })
        assertEquals(TargetKind.CHECK_GROUP, t.byLabel("RÉGIME SÉCURITÉ SOCIALE").kind)
        assertEquals(TargetKind.TEXT, t.byLabel("NOM").kind)
    }

    @Test
    fun valueRectStartsAfterTheColonAndStopsBeforeTheNextLabelOfTheLine() {
        val t = targets(pessac.map { perChar(it.text, it.x, it.y) })
        val nom = t.byLabel("NOM")
        val colonRight = 40f + "NOM :".length * charWidth
        assertEquals(colonRight + 2f, nom.rect!!.left, 0.01f)
        assertEquals(300f - 2f, nom.rect.right, 0.01f)
        assertEquals(100f, nom.rect.top, 0.01f)
        // The last label of a line runs to the page margin.
        assertEquals(size.width - 24f, t.byLabel("PRÉNOM").rect!!.right, 0.01f)
        assertNotNull(nom.labelRect)
        assertTrue(nom.labelRect!!.right <= nom.rect!!.left)
    }

    @Test
    fun optionBoxesAreTheBoxGlyphs() {
        val t = targets(pessac.map { perChar(it.text, it.x, it.y) })
        val sex = t.byLabel("GARÇON / FILLE")
        // "GARÇON □ FILLE □": the first box is the 8th character, the second the 16th.
        assertEquals(300f + 7 * charWidth, sex.options[0].box!!.left, 0.01f)
        assertEquals(300f + 15 * charWidth, sex.options[1].box!!.left, 0.01f)
        val regime = t.byLabel("RÉGIME SÉCURITÉ SOCIALE")
        assertEquals(4, regime.options.count { it.box != null })
    }

    @Test
    fun separateRunsOnTheSameRowAreJoinedIntoALine() {
        val runs = listOf(
            perChar("NOM", 40f, 100f), perChar(":", 70f, 100f),
            perChar("PRÉNOM", 300f, 100.5f), perChar(":", 345f, 100.5f),
            perChar("GARÇON", 300f, 130f), perChar("□", 340f, 130f), perChar("FILLE", 350f, 130f), perChar("□", 385f, 130f),
        )
        val t = targets(runs)
        assertEquals(listOf("NOM", "PRÉNOM", "GARÇON / FILLE"), t.map { it.label })
        assertEquals(listOf("GARÇON", "FILLE"), t[2].options.map { it.label })
    }

    @Test
    fun dottedLeadersMakeALabelToo() {
        val t = targets(listOf(perChar("Adresse ........................ Ville ..........", 40f, 100f)))
        assertEquals(listOf("Adresse", "Ville"), t.map { it.label })
        // The leaders are the writing area.
        assertEquals(40f + "Adresse ".length * charWidth, t[0].rect!!.left, 0.01f)
    }

    @Test
    fun aSentenceThatEndsWithAColonIsNotALabel() {
        val t = targets(listOf(perChar(pessac.last().text, 40f, 300f)))
        assertTrue(t.isEmpty())
    }

    @Test
    fun oneBoxPerRunGivesApproximatePositions() {
        val t = targets(pessac.map { perRun(it.text, it.x, it.y) })
        assertEquals(8, t.size)
        assertTrue(t.all { it.source == TargetSource.APPROXIMATE })
        val nom = t.byLabel("NOM")
        assertNotNull(nom.rect)
        assertTrue(nom.rect!!.right <= 300f)
        val sex = t.byLabel("GARÇON / FILLE")
        assertTrue(sex.options.all { it.box != null })
        // Estimated across the run: the first box is left of the second.
        assertTrue(sex.options[0].box!!.left < sex.options[1].box!!.left)
    }

    @Test
    fun noBoundsGivesLabelsWithoutPositions() {
        val result = TargetExtractor.extract(listOf(input(pessac.map { noBounds(it.text) })))
        result as ExtractionResult.Found
        assertEquals(8, result.targets.size)
        assertFalse(result.positioned)
        assertTrue(result.targets.all { it.rect == null && it.labelRect == null })
        assertEquals(listOf("GÉNÉRAL", "MARITIME", "MSA", "AUTRES"), result.targets.byLabel("RÉGIME SÉCURITÉ SOCIALE").options.map { it.label })
        assertTrue(result.targets.byLabel("GARÇON / FILLE").options.all { it.box == null })
    }

    private fun assertFalse(value: Boolean) = org.junit.Assert.assertFalse(value)

    @Test
    fun aWholePageRunWithOneBoxPerCharacterIsSplitIntoLines() {
        val text = "NOM :\nPRÉNOM :\nGARÇON □ FILLE □"
        var line = 0
        val bounds = text.indices.map { i ->
            val box = PageRect(40f + i * 4f, 50f + line * 30f, 44f + i * 4f, 60f + line * 30f)
            if (text[i] == '\n') line++
            box
        }
        // One text for the whole page: the boxes carry no line information, but the new lines split it.
        val t = targets(listOf(TextRun(text, bounds)))
        assertEquals(listOf("NOM", "PRÉNOM", "GARÇON / FILLE"), t.map { it.label })
    }

    @Test
    fun boundsOutsideThePageAreDroppedNotPlacedWrongly() {
        // User space values of a page rotated by the platform: far outside the displayed size.
        val t = targets(listOf(perChar("NOM :", 40f, 5000f)))
        assertEquals(listOf("NOM"), t.map { it.label })
        assertNull(t[0].rect)
    }

    @Test
    fun userSpaceBoundsAreMappedWithRotationAndCropBox() {
        // Crop box origin (10, 20), 600 x 800, page turned by 90: displayed size is 800 x 600.
        val geometry = PageGeometry(10f, 20f, 600f, 800f, 90)
        val user = PageRect(110f, 220f, 150f, 230f) // left, top-y, right, bottom-y in user space (any corner order)
        val shown = TextBounds.toDisplayed(user, TextBoundsSpace.USER_SPACE, geometry)
        // 90: displayed = (v, u) with u = x - 10, v = y - 20.
        assertEquals(200f, shown.left, 0.01f)
        assertEquals(100f, shown.top, 0.01f)
        assertEquals(210f, shown.right, 0.01f)
        assertEquals(140f, shown.bottom, 0.01f)
        assertEquals(user, TextBounds.toDisplayed(user, TextBoundsSpace.DISPLAYED, geometry))
        // The mapped boxes are then on the displayed page.
        assertTrue(TextBounds.plausible(listOf(shown), PageSize(800f, 600f)))
        assertFalse(TextBounds.plausible(listOf(user), PageSize(100f, 100f)))
    }

    @Test
    fun rotatedPageTargetsKeepDisplayedCoordinates() {
        val geometry = PageGeometry(10f, 20f, 600f, 800f, 90)
        val displaySize = PageSize(800f, 600f)
        // A page "NOM :" laid out in user space, rotated into the displayed page.
        val userRuns = listOf(
            TextRun("NOM :", "NOM :".indices.map { PageRect(110f, 220f + it * 6f, 120f, 226f + it * 6f) }),
        )
        val runs = userRuns.map { r ->
            TextRun(r.text, r.bounds.map { TextBounds.toDisplayed(it, TextBoundsSpace.USER_SPACE, geometry) })
        }
        val t = TargetExtractor.forPage(TargetExtractor.PageInput(0, displaySize, emptyList(), runs))
        assertEquals(listOf("NOM"), t.map { it.label })
        // After 90 degrees the user-space y step becomes the displayed x step: the text reads left to right.
        assertEquals(100f, t[0].labelRect!!.top, 0.01f)
        assertTrue(t[0].rect!!.left > t[0].labelRect!!.right)
    }

    @Test
    fun scannedPdfIsNoTextLayer() {
        assertEquals(ExtractionResult.NoTextLayer, TargetExtractor.extract(listOf(input(emptyList()), input(listOf(noBounds("  "))))))
    }

    @Test
    fun textWithoutLabelsIsNoTargets() {
        assertEquals(ExtractionResult.NoTargets, TargetExtractor.extract(listOf(input(listOf(perChar("Bonjour tout le monde", 40f, 50f))))))
    }

    @Test
    fun searchForCommonLabelsIsALastResortForPagesWithNoTextAtAll() = runTest {
        val hit = PageRect(40f, 100f, 70f, 110f)
        val withText = FakePdfEngine(pageCount = 1, runsByPage = mapOf(0 to listOf(perChar("NOM :", 40f, 100f))), searchHits = mapOf("PRÉNOM" to hit))
        val a = TargetExtractor.extract(withText) as ExtractionResult.Found
        assertEquals(listOf("NOM"), a.targets.map { it.label })

        val searched = FakePdfEngine(pageCount = 1, searchHits = mapOf("NOM" to hit))
        val b = TargetExtractor.extract(searched) as ExtractionResult.Found
        assertEquals(listOf("Nom"), b.targets.map { it.label })
        assertEquals(TargetSource.APPROXIMATE, b.targets[0].source)
        assertTrue(b.targets[0].rect!!.left >= hit.right)

        assertEquals(ExtractionResult.NoTextLayer, TargetExtractor.extract(FakePdfEngine(pageCount = 1)))
    }

    // ---- AcroForm ----

    private fun field(index: Int, kind: FieldKind, rect: PageRect, label: String = "", readOnly: Boolean = false, checked: Boolean = false, text: String = "") =
        FormField(index, 0, kind, rect, label, text = text, checked = checked, readOnly = readOnly)

    @Test
    fun acroFormFieldsBecomeTargetsAndTakeTheNearestLabelWhenUnnamed() {
        val fields = listOf(
            field(0, FieldKind.TEXT, PageRect(80f, 98f, 290f, 112f), "Nom de l'enfant", text = "Dupont"),
            field(1, FieldKind.TEXT, PageRect(390f, 98f, 560f, 112f)),
            field(2, FieldKind.TEXT, PageRect(80f, 188f, 560f, 202f), readOnly = true, label = "Fixe"),
            field(3, FieldKind.TEXT, PageRect(10f, 700f, 20f, 710f)),
        )
        val t = TargetExtractor.forPage(input(listOf(perChar("NOM :", 40f, 100f), perChar("PRÉNOM :", 300f, 100f)), fields))
        val nom = t.byLabel("Nom de l'enfant")
        assertEquals(TargetSource.ACROFORM, nom.source)
        assertEquals(0, nom.fieldIndex)
        assertEquals("Dupont", nom.current)
        // The unnamed field took the label that is left of it on the same row.
        assertEquals(1, t.byLabel("PRÉNOM").fieldIndex)
        // Read-only and unlabelled fields are not offered, and the text target on a field is not offered twice.
        assertEquals(listOf("Nom de l'enfant", "PRÉNOM"), t.map { it.label })
    }

    @Test
    fun checkBoxesOnOneRowMakeOneGroup() {
        val fields = listOf(
            field(0, FieldKind.CHECKBOX, PageRect(340f, 128f, 350f, 138f), "GARÇON"),
            field(1, FieldKind.CHECKBOX, PageRect(390f, 128f, 400f, 138f), "FILLE", checked = true),
        )
        val t = TargetExtractor.forPage(input(emptyList(), fields))
        assertEquals(1, t.size)
        val group = t[0]
        assertEquals(TargetKind.CHECK_GROUP, group.kind)
        assertEquals("GARÇON / FILLE", group.label)
        assertEquals(listOf(0, 1), group.options.map { it.fieldIndex })
        assertEquals("FILLE", group.current)
    }

    @Test
    fun choiceFieldKeepsItsOptions() {
        val f = FormField(0, 0, FieldKind.CHOICE, PageRect(80f, 98f, 290f, 112f), "Régime", options = listOf(FieldOption("Général", false), FieldOption("MSA", true)))
        val t = TargetExtractor.forPage(input(emptyList(), listOf(f)))
        assertEquals(TargetKind.CHOICE, t[0].kind)
        assertEquals(listOf("Général", "MSA"), t[0].options.map { it.label })
    }
}
