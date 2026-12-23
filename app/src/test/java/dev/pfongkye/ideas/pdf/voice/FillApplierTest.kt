package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.FakePdfEngine
import dev.pfongkye.ideas.pdf.FieldKind
import dev.pfongkye.ideas.pdf.FieldOption
import dev.pfongkye.ideas.pdf.FormChange
import dev.pfongkye.ideas.pdf.FormField
import dev.pfongkye.ideas.pdf.MarkItem
import dev.pfongkye.ideas.pdf.MarkKind
import dev.pfongkye.ideas.pdf.OverlayEditor
import dev.pfongkye.ideas.pdf.PageGeometry
import dev.pfongkye.ideas.pdf.PageRect
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.Pt
import dev.pfongkye.ideas.pdf.TextItem
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class FillGeometryTest {
    private val page = PageSize(595f, 842f)

    /** "Nom :" at x 50..80, row 100..110, writing area after the colon up to x 300. */
    private fun nameTarget(right: Float = 300f) = FillTarget(
        "p1t1", 0, TargetKind.TEXT, "Nom",
        rect = PageRect(84f, 100f, right, 110f), labelRect = PageRect(50f, 100f, 80f, 110f),
    )

    @Test
    fun theTextStartsJustAfterTheWritingAreaOnTheBaselineOfTheLabel() {
        val at = FillGeometry.placeText(nameTarget(), "Martin", 9f, page, emptyList())!!
        assertEquals(84f, at.x, 0.01f)
        assertEquals(9f, at.size, 0.01f)
        // The bottom of the item is the bottom of the label.
        assertEquals(110f, at.y + FillGeometry.lineHeight(at.size), 0.01f)
        assertFalse(at.tight)
    }

    @Test
    fun theGapAfterTheLabelIsKeptWhenTheAreaStartsRightAfterIt() {
        val target = nameTarget().copy(rect = PageRect(81f, 100f, 300f, 110f))
        assertEquals(83f, FillGeometry.placeText(target, "Martin", 9f, page, emptyList())!!.x, 0.01f)
    }

    @Test
    fun theUsersLastSizeIsUsed() {
        assertEquals(12f, FillGeometry.placeText(nameTarget(), "Martin", 12f, page, emptyList())!!.size, 0.01f)
    }

    @Test
    fun aTextShrinksToEndBeforeTheNextLabelOfTheRow() {
        val next = PageRect(120f, 101f, 170f, 111f)
        val at = FillGeometry.placeText(nameTarget(), "Martinez", 9f, page, listOf(next))!!
        assertTrue(at.size < 9f)
        assertTrue("ends before the next label", at.x + FillGeometry.textWidth("Martinez", at.size) <= next.left - FillGeometry.NEXT_GAP + 0.01f)
        assertFalse(at.tight)
    }

    @Test
    fun aLabelOnAnotherRowIsNotAnObstacle() {
        val below = PageRect(130f, 130f, 170f, 140f)
        assertEquals(9f, FillGeometry.placeText(nameTarget(), "Martinez", 9f, page, listOf(below))!!.size, 0.01f)
    }

    @Test
    fun aTextThatCannotFitIsTightAtTheSmallestSize() {
        val next = PageRect(100f, 100f, 140f, 110f)
        val at = FillGeometry.placeText(nameTarget(), "Jean-Baptiste Dupont", 9f, page, listOf(next))!!
        assertEquals(6f, at.size, 0.01f)
        assertTrue(at.tight)
    }

    @Test
    fun aTextNextToThePageEdgeStaysInside() {
        val target = FillTarget(
            "p1t1", 0, TargetKind.TEXT, "Ville",
            rect = PageRect(570f, 100f, 650f, 110f), labelRect = PageRect(530f, 100f, 565f, 110f),
        )
        val at = FillGeometry.placeText(target, "Villeurbanne", 9f, page, emptyList())!!
        assertTrue(at.x >= 0f)
        assertTrue("inside the page", at.x + FillGeometry.textWidth("Villeurbanne", at.size) <= page.width - FillGeometry.EDGE + 0.01f)
        assertTrue(at.tight)
    }

    @Test
    fun aRowAtTheBottomEdgeIsMovedInside() {
        val target = nameTarget().copy(rect = PageRect(84f, 835f, 300f, 850f), labelRect = PageRect(50f, 835f, 80f, 850f))
        val at = FillGeometry.placeText(target, "Martin", 9f, page, emptyList())!!
        assertTrue(at.y + FillGeometry.lineHeight(at.size) <= page.height + 0.01f)
        assertTrue(at.tight)
    }

    @Test
    fun noWritingAreaMeansNoPlacement() {
        assertNull(FillGeometry.placeText(nameTarget().copy(rect = null), "x", 9f, page, emptyList()))
    }

    @Test
    fun aTickIsCentredOnItsBoxAndInsideThePage() {
        val at = FillGeometry.placeTick(PageRect(100f, 200f, 108f, 208f), page)
        assertEquals(104f, at.x + at.size / 2, 0.01f)
        assertEquals(204f, at.y + at.size / 2, 0.01f)
        val corner = FillGeometry.placeTick(PageRect(0f, 0f, 6f, 6f), page)
        assertTrue(corner.x >= 0f && corner.y >= 0f)
        val far = FillGeometry.placeTick(PageRect(590f, 838f, 600f, 850f), page)
        assertTrue(far.x + far.size <= page.width && far.y + far.size <= page.height)
    }

    /** A page rotated 90 degrees with a crop box that does not start at the origin: the label is read in user space and mapped to the displayed page. */
    private fun displayed(geometry: PageGeometry, ux1: Float, uy1: Float, ux2: Float, uy2: Float): PageRect {
        val a = geometry.userToDisplay(Pt(ux1, uy1))
        val b = geometry.userToDisplay(Pt(ux2, uy2))
        return PageRect(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
    }

    @Test
    fun rotatedPagesAndCropBoxesPlaceTheTextInTheDisplayedPage() {
        for (rotation in listOf(0, 90, 180, 270)) {
            val g = PageGeometry(boxLeft = 12f, boxBottom = 20f, boxWidth = 595f, boxHeight = 842f, rotation = rotation)
            val size = PageSize(g.displayWidth, g.displayHeight)
            val label = displayed(g, 100f, 700f, 130f, 710f)
            val area = displayed(g, 134f, 700f, 400f, 710f)
            val target = FillTarget("p1t1", 0, TargetKind.TEXT, "Nom", rect = area, labelRect = label)
            val at = FillGeometry.placeText(target, "Martin", 9f, size, emptyList())!!
            val width = FillGeometry.textWidth("Martin", at.size)
            assertTrue("rotation $rotation: inside, x=${at.x}", at.x >= 0f && at.x + width <= size.width)
            assertTrue("rotation $rotation: inside, y=${at.y}", at.y >= 0f && at.y + FillGeometry.lineHeight(at.size) <= size.height)
            // Same row as the label, whatever the rotation, when the writing area is on the row of the label.
            if (rotation == 0 || rotation == 180) assertEquals(label.bottom, at.y + FillGeometry.lineHeight(at.size), 0.01f)
        }
    }
}

class FillApplierTest {
    private val page = PageSize(595f, 842f)

    private fun item(target: FillTarget, value: String, option: Int? = null, accepted: Boolean = true) =
        ReviewItem(target, value, option, "quote", flagged = false, accepted = accepted)

    private fun applier(engine: FakePdfEngine, overlay: OverlayEditor, size: Float = 9f) = FillApplier(
        overlay = overlay,
        pageSize = { page },
        fields = engine::fields,
        applyField = { f, c -> engine.apply(f.page, f, c) },
        textSize = { size },
        newId = counter(),
    )

    private fun counter(): () -> String {
        var n = 0
        return { "id${++n}" }
    }

    private val flatName = FillTarget(
        "p1t1", 0, TargetKind.TEXT, "Nom",
        rect = PageRect(84f, 100f, 300f, 110f), labelRect = PageRect(50f, 100f, 80f, 110f),
    )
    private val flatSex = FillTarget(
        "p1t2", 0, TargetKind.CHECK_GROUP, "Sexe",
        options = listOf(TargetOption("Garçon", PageRect(100f, 200f, 108f, 208f)), TargetOption("Fille", PageRect(150f, 200f, 158f, 208f))),
        rect = PageRect(100f, 200f, 158f, 208f),
    )

    @Test
    fun anAcroFormTextIsSetThroughTheEngine() = runTest {
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1))))
        val target = FillTarget("p1t1", 0, TargetKind.TEXT, "Champ 1", source = TargetSource.ACROFORM, fieldIndex = 1)
        val overlay = OverlayEditor()
        val report = applier(engine, overlay).apply(listOf(item(target, "Martin")), listOf(target))
        assertEquals(listOf(Triple(0, 1, FormChange.SetText("Martin") as FormChange)), engine.applied)
        assertEquals(ApplyReport(applied = 1, fieldEdits = 1), report)
        assertFalse("no flat item and no undo step for a form edit", overlay.canUndo.value)
    }

    @Test
    fun aTextLongerThanTheFieldLimitIsCutAndFlagged() = runTest {
        val field = FakePdfEngine.field(1).copy(maxLength = 4)
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(field)))
        val target = FillTarget("p1t1", 0, TargetKind.TEXT, "Champ 1", source = TargetSource.ACROFORM, fieldIndex = 1)
        val report = applier(engine, OverlayEditor()).apply(listOf(item(target, "Martin")), listOf(target))
        assertEquals(FormChange.SetText("Mart"), engine.applied.single().third)
        assertEquals(1, report.tight)
    }

    @Test
    fun checkboxesAndRadiosAreToggledOnlyWhenNotChecked() = runTest {
        val boy = FakePdfEngine.field(3, kind = FieldKind.RADIO)
        val girl = FakePdfEngine.field(4, kind = FieldKind.RADIO).copy(checked = true)
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(boy, girl)))
        val group = FillTarget(
            "p1t2", 0, TargetKind.CHECK_GROUP, "Sexe",
            options = listOf(TargetOption("Garçon", fieldIndex = 3), TargetOption("Fille", fieldIndex = 4)), source = TargetSource.ACROFORM,
        )
        val report = applier(engine, OverlayEditor()).apply(listOf(item(group, "Garçon", 0)), listOf(group))
        assertEquals(listOf(Triple(0, 3, FormChange.Toggle as FormChange)), engine.applied)
        assertEquals(1, report.applied)
        assertEquals(1, report.fieldEdits)
        engine.applied.clear()
        applier(engine, OverlayEditor()).apply(listOf(item(group, "Fille", 1)), listOf(group))
        assertTrue("already checked: nothing toggled", engine.applied.isEmpty())
    }

    @Test
    fun aChoiceIsSetByIndex() = runTest {
        val combo = FakePdfEngine.field(5, kind = FieldKind.CHOICE).copy(options = listOf(FieldOption("A", false), FieldOption("B", false)))
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(combo)))
        val target = FillTarget(
            "p1t3", 0, TargetKind.CHOICE, "Classe", options = listOf(TargetOption("A"), TargetOption("B")),
            source = TargetSource.ACROFORM, fieldIndex = 5,
        )
        applier(engine, OverlayEditor()).apply(listOf(item(target, "B", 1)), listOf(target))
        assertEquals(FormChange.SetChoice(listOf(1)), engine.applied.single().third)
    }

    @Test
    fun aFieldTheEngineRefusesOrCannotFindIsCountedNotLost() = runTest {
        val engine = FakePdfEngine(fieldsByPage = mapOf(0 to listOf(FakePdfEngine.field(1))), accept = false)
        val refused = FillTarget("p1t1", 0, TargetKind.TEXT, "A", source = TargetSource.ACROFORM, fieldIndex = 1)
        val missing = FillTarget("p1t9", 0, TargetKind.TEXT, "B", source = TargetSource.ACROFORM, fieldIndex = 9)
        val report = applier(engine, OverlayEditor()).apply(listOf(item(refused, "x"), item(missing, "y")), listOf(refused, missing))
        assertEquals(2, report.refused)
        assertEquals(0, report.applied)
    }

    @Test
    fun aFlatFormGetsTextItemsAndTicksAsOneUndoStep() = runTest {
        val overlay = OverlayEditor(listOf(TextItem("old", 0, 1f, 1f, 9f, "old")))
        val report = applier(FakePdfEngine(), overlay, size = 11f)
            .apply(listOf(item(flatName, "Martin"), item(flatSex, "Fille", 1)), listOf(flatName, flatSex))
        assertEquals(2, report.applied)
        assertEquals(2, report.overlayItems)
        val items = overlay.items.value
        assertEquals(listOf("old", "id1", "id2"), items.map { it.id })
        val text = items[1] as TextItem
        assertEquals("Martin", text.text)
        assertEquals(11f, text.size, 0.01f)
        assertEquals(84f, text.x, 0.01f)
        val tick = items[2] as MarkItem
        assertEquals(MarkKind.TICK, tick.kind)
        assertEquals(154f, tick.x + tick.size / 2, 0.01f)

        overlay.undo()
        assertEquals("one undo removes the whole batch", listOf("old"), overlay.items.value.map { it.id })
        assertTrue("and no step is left behind it", !overlay.canUndo.value)
        overlay.redo()
        assertEquals("one redo restores it", listOf("old", "id1", "id2"), overlay.items.value.map { it.id })
    }

    @Test
    fun createdItemsStayEditableAndDraggable() = runTest {
        val overlay = OverlayEditor()
        applier(FakePdfEngine(), overlay).apply(listOf(item(flatName, "Martin"), item(flatSex, "Fille", 1)), listOf(flatName, flatSex))
        val text = overlay.items.value[0] as TextItem
        val mark = overlay.items.value[1] as MarkItem
        overlay.replace(text.movedTo(200f, 300f).copy(text = "Dupont"))
        overlay.replace(mark.movedTo(10f, 10f))
        assertEquals(200f, overlay.items.value[0].x, 0.01f)
        assertEquals("Dupont", (overlay.items.value[0] as TextItem).text)
        assertEquals(10f, overlay.items.value[1].x, 0.01f)
        assertNotNull(overlay.items.value[0].withSize(14f))
    }

    @Test
    fun aTickWithoutABoxIsSkippedAndNamed() = runTest {
        val noBox = flatSex.copy(options = listOf(TargetOption("Garçon"), TargetOption("Fille")))
        val overlay = OverlayEditor()
        val report = applier(FakePdfEngine(), overlay).apply(listOf(item(noBox, "Fille", 1)), listOf(noBox))
        assertEquals(listOf("Sexe"), report.ticksSkipped)
        assertEquals(0, report.applied)
        assertTrue(overlay.items.value.isEmpty())
        assertFalse(overlay.canUndo.value)
    }

    @Test
    fun aGuessedBoxIsNotTicked() = runTest {
        val guessed = flatSex.copy(source = TargetSource.APPROXIMATE)
        val overlay = OverlayEditor()
        val report = applier(FakePdfEngine(), overlay).apply(listOf(item(guessed, "Fille", 1)), listOf(guessed))
        assertEquals(listOf("Sexe"), report.ticksSkipped)
        assertTrue(overlay.items.value.isEmpty())
    }

    @Test
    fun aTextWithoutAWritingAreaIsListedNotPlaced() = runTest {
        val lost = flatName.copy(rect = null, labelRect = null)
        val overlay = OverlayEditor()
        val report = applier(FakePdfEngine(), overlay).apply(listOf(item(lost, "Martin")), listOf(lost))
        assertEquals(listOf(NotPlaced("Nom", "Martin")), report.notPlaced)
        assertTrue(overlay.items.value.isEmpty())
    }

    @Test
    fun theNextLabelOfAnotherTargetIsAvoided() = runTest {
        val city = FillTarget(
            "p1t3", 0, TargetKind.TEXT, "Ville",
            rect = PageRect(184f, 100f, 400f, 110f), labelRect = PageRect(150f, 100f, 180f, 110f),
        )
        val overlay = OverlayEditor()
        // The area of "Nom" was not shortened by the extractor here: the applier does it from the label list.
        applier(FakePdfEngine(), overlay).apply(listOf(item(flatName, "Martinez-Dupont")), listOf(flatName, city))
        val text = overlay.items.value.single() as TextItem
        assertTrue(text.x + FillGeometry.textWidth(text.text, text.size) <= city.labelRect!!.left)
    }

    @Test
    fun anEmptyBatchLeavesTheHistoryAlone() = runTest {
        val overlay = OverlayEditor()
        val report = applier(FakePdfEngine(), overlay).apply(emptyList(), emptyList())
        assertEquals(ApplyReport(), report)
        assertFalse(overlay.canUndo.value)
    }

    @Test
    fun pagesOfTheTargetsAreUsedForFieldsAndSizes() = runTest {
        val engine = FakePdfEngine(fieldsByPage = mapOf(1 to listOf(FakePdfEngine.field(1, page = 1))))
        val target = FillTarget("p2t1", 1, TargetKind.TEXT, "Champ", source = TargetSource.ACROFORM, fieldIndex = 1)
        applier(engine, OverlayEditor()).apply(listOf(item(target, "x")), listOf(target))
        assertEquals(1, engine.applied.single().first)
    }

    @Suppress("unused")
    private fun formField(index: Int): FormField = FakePdfEngine.field(index)
}
