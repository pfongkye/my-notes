package dev.pfongkye.ideas.learn.tree

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import dev.pfongkye.ideas.learn.tree.model.TreeNavState
import dev.pfongkye.ideas.learn.tree.model.TreeView
import dev.pfongkye.ideas.learn.tree.ui.DomainMapView
import dev.pfongkye.ideas.learn.tree.ui.LearnTreeDemoScreen
import dev.pfongkye.ideas.learn.tree.ui.MapCameraState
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

/** Renders the skill tree screens (wheel, domain map, list) into docs/pr-screenshots/learn/step5-navigation, in English and French. Skipped unless Gradle is run with -Pscreenshots. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class LearnTreeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val small = SampleTrees.small()
    private val big = SampleTrees.generate(200)

    private fun shoot(name: String, width: Int = 360, height: Int = 780, fontScale: Float = 1f, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val out = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-w${width}dp-h${height}dp")
            compose.setContent {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                    IdeasTheme { Box(Modifier.size(width.dp, height.dp)) { content() } }
                }
            }
            compose.onRoot().captureRoboImage(File(out, "$name-$lang.png").path)
        }
    }

    private fun demo(nav: TreeNavState, tree: dev.pfongkye.ideas.learn.tree.model.SkillTree = small) = @Composable {
        LearnTreeDemoScreen(tree = tree, reducedMotion = true, initialNav = nav)
    }

    @Test
    fun wheelDefault() = shoot("wheel-default", content = demo(TreeNavState(TreeView.WHEEL, "maths")))

    @Test
    fun wheelDeepRings() = shoot("wheel-deep-rings", content = demo(TreeNavState(TreeView.WHEEL, "software")))

    @Test
    fun wheelLockedAndDecay() = shoot("wheel-locked-decay", content = demo(TreeNavState(TreeView.WHEEL, "ai", "agents")))

    @Test
    fun wheelSmallPhone() = shoot("wheel-small-phone", width = 320, height = 568, content = demo(TreeNavState(TreeView.WHEEL, "software")))

    @Test
    fun wheelLargeFont() = shoot("wheel-large-font", fontScale = 1.5f, content = demo(TreeNavState(TreeView.WHEEL, "engineering")))

    @Test
    fun wheelTwoHundredNodes() = shoot("wheel-200-nodes", content = demo(TreeNavState(TreeView.WHEEL, "d0"), big))

    @Test
    fun mapDefault() = shoot("map-default", content = demo(TreeNavState(TreeView.MAP), big))

    @Test
    fun mapRotated() = shoot("map-rotated") {
        val cam = MapCameraState(MapCamera(yaw = 2.2f, pitch = 0.45f, zoom = 1.25f))
        IdeasTheme {
            DomainMapView(big, cam, null, {}, {}, TreeMotion(true), Modifier.size(360.dp, 780.dp))
        }
    }

    @Test
    fun mapSmallTree() = shoot("map-small-tree", content = demo(TreeNavState(TreeView.MAP)))

    @Test
    fun listDefault() = shoot("list-default", content = demo(TreeNavState(TreeView.LIST)))

    @Test
    fun listLargeFont() = shoot("list-large-font", fontScale = 1.5f, content = demo(TreeNavState(TreeView.LIST, null, "ai")))

    @Test
    fun listSmallPhone() = shoot("list-small-phone", width = 320, height = 568, content = demo(TreeNavState(TreeView.LIST)))
}
