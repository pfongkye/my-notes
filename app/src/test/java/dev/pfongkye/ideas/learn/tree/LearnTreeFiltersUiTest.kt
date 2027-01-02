package dev.pfongkye.ideas.learn.tree

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.layout.MapLayout
import dev.pfongkye.ideas.learn.tree.layout.ProjectedScene
import dev.pfongkye.ideas.learn.tree.layout.SunburstLayout
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillNode
import dev.pfongkye.ideas.learn.tree.model.SkillState
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeFilter
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView
import dev.pfongkye.ideas.learn.tree.ui.CALLOUT_TAG
import dev.pfongkye.ideas.learn.tree.ui.DomainMapView
import dev.pfongkye.ideas.learn.tree.ui.LearnTreeDemoScreen
import dev.pfongkye.ideas.learn.tree.ui.MAP_TAG
import dev.pfongkye.ideas.learn.tree.ui.MapCameraState
import dev.pfongkye.ideas.learn.tree.ui.WHEEL_TAG
import dev.pfongkye.ideas.ui.IdeasTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.cos
import kotlin.math.sin

/** Callout, selection rule, hover, focus, filters shared by map, wheel and list. Reduced motion everywhere, so nothing waits for an animation. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnTreeFiltersUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val small = SampleTrees.small()
    private val longTitle = "Introduction to the fundamentals of quantum chromodynamics"

    /** Two leaves under one domain: a very long title (label is cut off) and a short one (label fits). */
    private val twoLeaves = SkillTree(
        listOf(
            SkillNode("d", null, "Physics", 0.5f),
            SkillNode("long", "d", longTitle, 0.42f, dueCount = 2, level = 1),
            SkillNode("short", "d", "Atoms", 0.1f, locked = true),
        ),
    )

    private fun show(tree: SkillTree, nav: TreeNavState, filter: TreeFilter = TreeFilter(), open: Boolean = false, opened: MutableList<String> = mutableListOf()) =
        compose.setContent {
            IdeasTheme { LearnTreeDemoScreen(tree = tree, reducedMotion = true, initialNav = nav, onOpenSkill = { opened += it }, initialFilter = filter, initialFiltersOpen = open) }
        }

    /** Touch position of the middle of the sector [id] on the wheel canvas. */
    private fun sectorCentre(tree: SkillTree, centerId: String, id: String): Offset {
        val size = compose.onNodeWithTag(WHEEL_TAG).fetchSemanticsNode().size
        val density = 3f
        val radiusPx = size.width / 2f - 4f * density
        val s = SunburstLayout.build(tree, centerId)[id]!!
        val a = Math.toRadians(s.midDeg.toDouble())
        return Offset((size.width / 2f + s.midR * radiusPx * sin(a)).toFloat(), (size.height / 2f - s.midR * radiusPx * cos(a)).toFloat())
    }

    private fun tapSector(tree: SkillTree, centerId: String, id: String) {
        val p = sectorCentre(tree, centerId, id)
        compose.onNodeWithTag(WHEEL_TAG).performTouchInput { click(p) }
        compose.waitForIdle()
    }

    // Wheel: selection rule.
    @Test
    fun tappingACutOffSectorSelectsItAndShowsTheFullTitleWithoutOpening() {
        val opened = mutableListOf<String>()
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"), opened = opened)
        tapSector(twoLeaves, "d", "long")
        compose.onNodeWithTag(CALLOUT_TAG).assertIsDisplayed()
        compose.onNodeWithText(longTitle).assertIsDisplayed()
        compose.onNodeWithText("42% mastered").assertIsDisplayed()
        compose.onNodeWithText("Tap again to open").assertIsDisplayed()
        assertTrue(opened.isEmpty())
    }

    @Test
    fun secondTapOnTheSelectedSectorOpensTheLeaf() {
        val opened = mutableListOf<String>()
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"), opened = opened)
        tapSector(twoLeaves, "d", "long")
        tapSector(twoLeaves, "d", "long")
        assertEquals(listOf("long"), opened)
    }

    @Test
    fun tappingASectorWithAFullLabelOpensAtOnce() {
        val opened = mutableListOf<String>()
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"), opened = opened)
        tapSector(twoLeaves, "d", "short")
        assertEquals(listOf("short"), opened)
    }

    @Test
    fun tappingOutsideClearsTheCallout() {
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"))
        tapSector(twoLeaves, "d", "long")
        compose.onNodeWithTag(CALLOUT_TAG).assertIsDisplayed()
        // The top-left corner of the canvas is outside the circle.
        compose.onNodeWithTag(WHEEL_TAG).performTouchInput { click(Offset(2f, 2f)) }
        compose.waitForIdle()
        compose.onAllNodesWithText(longTitle).assertCountEquals(0)
    }

    @Test
    fun calloutShowsLockedAndUnlockedState() {
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"))
        tapSector(twoLeaves, "d", "long")
        compose.onNodeWithText("Unlocked", substring = true).assertExists()
        compose.onNodeWithText("2 cards due", substring = true).assertExists()
    }

    // Hover and keyboard focus.
    @Test
    fun mouseHoverShowsTheCalloutAndLeavingHidesIt() {
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"))
        val p = sectorCentre(twoLeaves, "d", "long")
        compose.onNodeWithTag(WHEEL_TAG).performMouseInput { moveTo(p) }
        compose.waitForIdle()
        compose.onNodeWithText(longTitle).assertIsDisplayed()
        // Hover alone is not a selection: there is no "tap again" hint.
        compose.onAllNodesWithText("Tap again to open").assertCountEquals(0)
        compose.onNodeWithTag(WHEEL_TAG).performMouseInput { moveTo(Offset(2f, 2f)) }
        compose.waitForIdle()
        compose.onAllNodesWithText(longTitle).assertCountEquals(0)
    }

    @Test
    fun keyboardFocusShowsTheCallout() {
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"))
        compose.onNode(hasContentDescription(longTitle, substring = true)).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithTag(CALLOUT_TAG).assertIsDisplayed()
    }

    @Test
    fun calloutLetsTouchesThroughToTheWheel() {
        // The callout sits above the sector and does not take taps: tapping the other sector still works while it is shown.
        val opened = mutableListOf<String>()
        show(twoLeaves, TreeNavState(TreeView.WHEEL, "d"), opened = opened)
        tapSector(twoLeaves, "d", "long")
        tapSector(twoLeaves, "d", "short")
        assertEquals(listOf("short"), opened)
    }

    // Filters shared by the three views.
    @Test
    fun filterSummaryAndClearButtonShowWhileAFilterIsSet() {
        show(small, TreeNavState(TreeView.LIST), TreeFilter(states = setOf(SkillState.LOCKED)))
        compose.onNodeWithText("3 of ${small.size} shown").assertIsDisplayed()
        compose.onNodeWithText("Clear filters").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("Clear filters").assertCountEquals(0)
    }

    @Test
    fun listDimsOrHidesNonMatchingRows() {
        show(small, TreeNavState(TreeView.LIST), TreeFilter(domains = setOf("maths")))
        // Dimmed but present.
        compose.onNodeWithText("History").assertExists()
        compose.onNodeWithText("Maths").assertExists()
    }

    @Test
    fun listHidesNonMatchingRowsWhenAsked() {
        show(small, TreeNavState(TreeView.LIST), TreeFilter(domains = setOf("maths"), hideNonMatching = true))
        compose.onNodeWithText("Maths").assertExists()
        compose.onAllNodesWithText("History").assertCountEquals(0)
        compose.onAllNodesWithText("Kotlin").assertCountEquals(0)
    }

    @Test
    fun theSameFilterAppliesToTheWheel() {
        show(small, TreeNavState(TreeView.WHEEL, "software"), TreeFilter(states = setOf(SkillState.LOCKED), hideNonMatching = true))
        // Only locked Agents (and its ancestors) remain below Software.
        compose.onNode(hasContentDescription("Agents, ", substring = true)).assertExists()
        compose.onAllNodes(hasContentDescription("Kotlin, ", substring = true)).assertCountEquals(0)
    }

    @Test
    fun hidingFilterThatRemovesTheWheelCentreFallsBackAndClearingBringsItBack() {
        show(small, TreeNavState(TreeView.WHEEL, "maths"), TreeFilter(domains = setOf("french"), hideNonMatching = true))
        compose.onAllNodes(hasContentDescription("Maths, centre of the wheel", substring = true)).assertCountEquals(0)
        compose.onNodeWithText("Clear filters").performClick()
        compose.waitForIdle()
        compose.onNode(hasContentDescription("Maths, centre of the wheel", substring = true)).assertExists()
    }

    @Test
    fun noMatchShowsAMessage() {
        show(small, TreeNavState(TreeView.MAP), TreeFilter(domains = setOf("history"), states = setOf(SkillState.MASTERED), hideNonMatching = true))
        compose.onNodeWithText("No skill matches these filters").assertIsDisplayed()
    }

    @Test
    fun filterPanelTogglesDomainsAndHide() {
        show(small, TreeNavState(TreeView.LIST), open = true)
        compose.onNodeWithText("Domains").assertIsDisplayed()
        compose.onNodeWithText("Due now").assertIsDisplayed()
        compose.onNodeWithText("Hide non-matching").assertIsDisplayed()
        // The panel has a domain chip; the list row "Maths" exists as well, so pick the chip (first match in tree order).
        compose.onAllNodesWithText("Maths")[0].performClick()
        compose.waitForIdle()
        // Summary row next to the Filters button and the button inside the panel.
        compose.onAllNodesWithText("Clear filters").assertCountEquals(2)
    }

    @Test
    fun onlyThisDomainFromTheWheelCalloutIsolatesTheDomain() {
        val two = SkillTree(
            twoLeaves.nodes + SkillNode("o", null, "Other", 0.3f) + SkillNode("o1", "o", "Something else", 0.3f),
        )
        show(two, TreeNavState(TreeView.WHEEL, "d"))
        tapSector(two, "d", "long")
        compose.onNodeWithText("Only this domain").performClick()
        compose.waitForIdle()
        // 3 nodes of the domain "Physics" remain out of 5.
        compose.onNodeWithText("3 of 5 shown").assertExists()
    }

    // Map.
    private val big = SampleTrees.generate(200)

    private fun showMap(camera: MapCameraState, onOpen: (String) -> Unit = {}) {
        compose.setContent {
            IdeasTheme { DomainMapView(big, camera, null, onOpen, {}, TreeMotion(true), Modifier.size(400.dp, 400.dp)) }
        }
        // The canvas projects the scene while drawing, and a plain test does not draw until asked: render one frame.
        compose.onNodeWithTag(MAP_TAG).captureToImage()
    }

    /** A first-level orb whose label is not drawn at the default zoom, and where it sits on screen. */
    private fun unlabelledOrb(): Pair<Int, Offset> {
        val layout = MapLayout(big)
        val scene = ProjectedScene(layout.count)
        scene.project(layout, MapCamera(), 1200f, 1200f)
        for (i in 0 until layout.count) {
            if (big.depth(big.nodes[i].id) != 1 || !scene.visible[i]) continue
            if (scene.sr[i] >= 60f) continue
            val p = Offset(scene.sx[i], scene.sy[i])
            if (scene.hitTest(p.x, p.y, 24f) == i && p.x in 100f..1100f && p.y in 100f..1100f) return i to p
        }
        error("no suitable orb")
    }

    @Test
    fun mapTapOnAnOrbWithoutLabelSelectsThenSecondTapOpens() {
        val opened = mutableListOf<String>()
        showMap(MapCameraState(), { opened += it })
        val (i, p) = unlabelledOrb()
        compose.onNodeWithTag(MAP_TAG).performTouchInput { click(p) }
        // A tap is confirmed only after the double-tap window has passed.
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        compose.onNodeWithTag(CALLOUT_TAG).assertIsDisplayed()
        compose.onNodeWithText(big.nodes[i].title).assertExists()
        assertTrue(opened.isEmpty())
        compose.onNodeWithTag(MAP_TAG).performTouchInput { click(p) }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertEquals(listOf(big.nodes[i].id), opened)
    }

    @Test
    fun mapHoverShowsTheCallout() {
        showMap(MapCameraState())
        val (_, p) = unlabelledOrb()
        compose.onNodeWithTag(MAP_TAG).performMouseInput { moveTo(p) }
        compose.waitForIdle()
        compose.onNodeWithTag(CALLOUT_TAG).assertIsDisplayed()
    }

    @Test
    fun mapDoubleTapZoomsTowardTheOrbWithoutAnimationWhenMotionIsReduced() {
        val cam = MapCameraState()
        showMap(cam)
        val (i, p) = unlabelledOrb()
        compose.onNodeWithTag(MAP_TAG).performTouchInput { doubleClick(p) }
        compose.waitForIdle()
        assertEquals(MapCamera.DOUBLE_TAP_ZOOM, cam.camera.zoom, 1e-3f)
        assertEquals(MapLayout(big).x[i], cam.camera.focusX, 1e-4f)
    }

    @Test
    fun resetViewRestoresTheDefaultCamera() {
        val cam = MapCameraState(MapCamera(yaw = 2f, zoom = 3f))
        showMap(cam)
        compose.onNodeWithText("Reset view").performClick()
        compose.waitForIdle()
        assertEquals(MapCamera(), cam.camera)
        compose.onNodeWithText("Reset view").assertIsNotEnabled()
    }

    @Test
    fun detailLineTellsHowManyLevelsShow() {
        showMap(MapCameraState())
        compose.onNodeWithText("Showing 2 of ", substring = true).assertExists()
    }

    // Reduced motion and strings.
    @Test
    fun reducedMotionMakesEveryDurationZero() {
        assertEquals(0, TreeMotion(true).millis(700))
        assertEquals(350, TreeMotion(false).millis(350))
    }
}
