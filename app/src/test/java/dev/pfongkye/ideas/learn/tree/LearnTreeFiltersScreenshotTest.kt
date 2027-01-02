package dev.pfongkye.ideas.learn.tree

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.layout.MapLayout
import dev.pfongkye.ideas.learn.tree.layout.ProjectedScene
import dev.pfongkye.ideas.learn.tree.layout.SunburstLayout
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillState
import dev.pfongkye.ideas.learn.tree.model.TreeFilter
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView
import dev.pfongkye.ideas.learn.tree.ui.LearnTreeDemoScreen
import dev.pfongkye.ideas.learn.tree.ui.MAP_TAG
import dev.pfongkye.ideas.learn.tree.ui.WHEEL_TAG
import dev.pfongkye.ideas.ui.IdeasTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the filters, callouts and level of detail of the tree screens into docs/pr-screenshots/learn/step5b-tree-filters, in English and French.
 * Skipped unless Gradle is run with -Pscreenshots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnTreeFiltersScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val small = SampleTrees.small()
    private val big = SampleTrees.generate(200)

    private fun shoot(name: String, act: ComposeContentTestRule.() -> Unit = {}, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h780dp")
            compose.setContent { IdeasTheme { Box(Modifier.size(360.dp, 780.dp)) { content() } } }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path) // first frame, so canvases project before any tap
            compose.act()
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    private fun demo(nav: TreeNavState, tree: dev.pfongkye.ideas.learn.tree.model.SkillTree = small, filter: TreeFilter = TreeFilter(), open: Boolean = false) = @Composable {
        LearnTreeDemoScreen(tree = tree, reducedMotion = true, initialNav = nav, initialFilter = filter, initialFiltersOpen = open)
    }

    private fun ComposeContentTestRule.tapWheel(centerId: String, id: String) {
        val size = onNodeWithTag(WHEEL_TAG).fetchSemanticsNode().size
        val r = size.width / 2f - 12f
        val s = SunburstLayout.build(small, centerId)[id]!!
        val a = Math.toRadians(s.midDeg.toDouble())
        val p = Offset((size.width / 2f + s.midR * r * sin(a)).toFloat(), (size.height / 2f - s.midR * r * cos(a)).toFloat())
        onNodeWithTag(WHEEL_TAG).performTouchInput { click(p) }
        waitForIdle()
    }

    /** Taps a first-level orb of the 200 node map whose label is not drawn, so the tap selects it and opens the callout. */
    private fun ComposeContentTestRule.tapUnlabelledOrb() {
        val size = onNodeWithTag(MAP_TAG).fetchSemanticsNode().size
        val layout = MapLayout(big)
        val scene = ProjectedScene(layout.count)
        scene.project(layout, MapCamera(), size.width.toFloat(), size.height.toFloat())
        val minLabel = 20f * 3f
        val i = (0 until layout.count).first {
            big.depth(big.nodes[it].id) == 1 && scene.visible[it] && scene.sr[it] < minLabel && scene.hitTest(scene.sx[it], scene.sy[it], 24f) == it &&
                scene.sx[it] in 80f..(size.width - 80f) && scene.sy[it] in 200f..(size.height - 200f)
        }
        val p = Offset(scene.sx[i], scene.sy[i])
        onNodeWithTag(MAP_TAG).performTouchInput { click(p) }
        mainClock.advanceTimeBy(600)
        waitForIdle()
    }

    @Test
    fun wheelSelectedSectorWithCallout() = shoot("wheel-callout", act = { tapWheel("software", "llm") }, content = demo(TreeNavState(TreeView.WHEEL, "software")))

    @Test
    fun mapCallout() = shoot("map-callout", act = { tapUnlabelledOrb() }, content = demo(TreeNavState(TreeView.MAP), big))

    @Test
    fun mapZoomedOut() = shoot("map-zoomed-out-lod", content = demo(TreeNavState(TreeView.MAP), big))

    @Test
    fun mapZoomedIn() = shoot("map-zoomed-in-lod") {
        val cam = dev.pfongkye.ideas.learn.tree.ui.MapCameraState(MapCamera(zoom = 3.2f))
        dev.pfongkye.ideas.learn.tree.ui.DomainMapView(big, cam, null, {}, {}, dev.pfongkye.ideas.learn.tree.model.TreeMotion(true), Modifier.size(360.dp, 780.dp))
    }

    @Test
    fun filtersOpen() = shoot("filters-open", content = demo(TreeNavState(TreeView.MAP), big, TreeFilter(domains = setOf("d0"), states = setOf(SkillState.DUE), masteryMin = 10, masteryMax = 90), open = true))

    @Test
    fun filtersActiveDimmedMap() = shoot("filters-dimmed-map", content = demo(TreeNavState(TreeView.MAP), big, TreeFilter(states = setOf(SkillState.DUE, SkillState.OVERDUE))))

    @Test
    fun filtersActiveHiddenMap() = shoot("filters-hidden-map", content = demo(TreeNavState(TreeView.MAP), big, TreeFilter(states = setOf(SkillState.DUE, SkillState.OVERDUE), hideNonMatching = true)))

    @Test
    fun filtersActiveDimmedWheel() = shoot("filters-dimmed-wheel", content = demo(TreeNavState(TreeView.WHEEL, "software"), small, TreeFilter(states = setOf(SkillState.DUE))))

    @Test
    fun filtersActiveHiddenWheel() = shoot("filters-hidden-wheel", content = demo(TreeNavState(TreeView.WHEEL, "software"), small, TreeFilter(states = setOf(SkillState.DUE), hideNonMatching = true)))

    @Test
    fun listWithFilter() = shoot("list-filter", content = demo(TreeNavState(TreeView.LIST), small, TreeFilter(states = setOf(SkillState.LOCKED, SkillState.MASTERED))))
}
