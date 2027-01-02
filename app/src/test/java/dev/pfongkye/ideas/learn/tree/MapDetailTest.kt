package dev.pfongkye.ideas.learn.tree

import dev.pfongkye.ideas.learn.tree.layout.LABEL_DOMAIN
import dev.pfongkye.ideas.learn.tree.layout.LABEL_OTHER
import dev.pfongkye.ideas.learn.tree.layout.LABEL_SELECTED
import dev.pfongkye.ideas.learn.tree.layout.LOD_ZOOM_ALL
import dev.pfongkye.ideas.learn.tree.layout.LOD_ZOOM_DEPTH_2
import dev.pfongkye.ideas.learn.tree.layout.LOD_ZOOM_DEPTH_3
import dev.pfongkye.ideas.learn.tree.layout.LabelPlacer
import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.layout.MapLayout
import dev.pfongkye.ideas.learn.tree.layout.ProjectedScene
import dev.pfongkye.ideas.learn.tree.layout.visibleDepth
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapDetailTest {
    @Test
    fun zoomedOutShowsDomainsAndFirstLevelOnly() {
        assertEquals(1, visibleDepth(MapCamera.MIN_ZOOM))
        assertEquals(1, visibleDepth(1f))
        assertEquals(1, visibleDepth(LOD_ZOOM_DEPTH_2 - 0.01f))
    }

    @Test
    fun deeperLevelsAppearAtTheNamedThresholds() {
        assertEquals(2, visibleDepth(LOD_ZOOM_DEPTH_2))
        assertEquals(2, visibleDepth(LOD_ZOOM_DEPTH_3 - 0.01f))
        assertEquals(3, visibleDepth(LOD_ZOOM_DEPTH_3))
        assertEquals(3, visibleDepth(LOD_ZOOM_ALL - 0.01f))
        assertEquals(Int.MAX_VALUE, visibleDepth(LOD_ZOOM_ALL))
        assertEquals(Int.MAX_VALUE, visibleDepth(MapCamera.MAX_ZOOM))
    }

    @Test
    fun thresholdsAreOrderedAndReachable() {
        assertTrue(1f < LOD_ZOOM_DEPTH_2 && LOD_ZOOM_DEPTH_2 < LOD_ZOOM_DEPTH_3 && LOD_ZOOM_DEPTH_3 < LOD_ZOOM_ALL && LOD_ZOOM_ALL <= MapCamera.MAX_ZOOM)
    }

    @Test
    fun visibleDepthNeverDecreasesWithZoom() {
        var last = 0
        var z = MapCamera.MIN_ZOOM
        while (z <= MapCamera.MAX_ZOOM) { val d = visibleDepth(z); assertTrue(d >= last); last = d; z += 0.05f }
    }

    // Label collision avoidance.
    private fun placer(vararg boxes: Triple<Int, Float, FloatArray>): LabelPlacer {
        val p = LabelPlacer(boxes.size)
        for ((cls, w, b) in boxes) p.add(0, cls, w, b[0], b[1], b[2], b[3])
        p.resolve(0f)
        return p
    }

    @Test
    fun separateLabelsAreAllKept() {
        val p = placer(
            Triple(LABEL_OTHER, 10f, floatArrayOf(0f, 0f, 50f, 10f)),
            Triple(LABEL_OTHER, 10f, floatArrayOf(60f, 0f, 110f, 10f)),
        )
        assertTrue(p.isAccepted(0) && p.isAccepted(1))
    }

    @Test
    fun selectedBeatsDomainBeatsBiggerOrb() {
        val box = floatArrayOf(0f, 0f, 50f, 10f)
        val a = placer(Triple(LABEL_OTHER, 999f, box), Triple(LABEL_DOMAIN, 1f, box), Triple(LABEL_SELECTED, 0f, box))
        assertFalse(a.isAccepted(0)); assertFalse(a.isAccepted(1)); assertTrue(a.isAccepted(2))
        val b = placer(Triple(LABEL_OTHER, 999f, box), Triple(LABEL_DOMAIN, 1f, box))
        assertFalse(b.isAccepted(0)); assertTrue(b.isAccepted(1))
    }

    @Test
    fun largerOrbWinsWithinAClass() {
        val box = floatArrayOf(0f, 0f, 50f, 10f)
        val p = placer(Triple(LABEL_OTHER, 5f, box), Triple(LABEL_OTHER, 30f, box))
        assertFalse(p.isAccepted(0)); assertTrue(p.isAccepted(1))
    }

    @Test
    fun paddingCountsAsOverlap() {
        val p = LabelPlacer(2)
        p.add(0, LABEL_OTHER, 2f, 0f, 0f, 50f, 10f)
        p.add(1, LABEL_OTHER, 1f, 51f, 0f, 100f, 10f)
        p.resolve(2f)
        assertTrue(p.isAccepted(0)); assertFalse(p.isAccepted(1))
    }

    @Test
    fun acceptedLabelsNeverOverlapOnARealProjection() {
        val tree = SampleTrees.generate(200)
        val layout = MapLayout(tree)
        val scene = ProjectedScene(layout.count)
        for (zoom in listOf(0.6f, 1f, 2f, 5f)) {
            scene.project(layout, MapCamera(zoom = zoom), 1080f, 2000f)
            val p = LabelPlacer(layout.count)
            for (i in 0 until layout.count) {
                if (!scene.visible[i]) continue
                val w = 30f + 6f * tree.nodes[i].title.length
                val ty = scene.sy[i] + scene.sr[i] + 40f
                p.add(i, if (layout.parentIndex[i] < 0) LABEL_DOMAIN else LABEL_OTHER, scene.sr[i], scene.sx[i] - w / 2, ty - 30f, scene.sx[i] + w / 2, ty + 10f)
            }
            p.resolve(0f)
            val kept = (0 until p.size).filter { p.isAccepted(it) }
            assertTrue(kept.isNotEmpty())
            // Re-run the box test on the accepted set through a second placer: all must be accepted when added alone.
            val again = LabelPlacer(kept.size)
            for (k in kept) {
                val i = p.nodeAt(k)
                val w = 30f + 6f * tree.nodes[i].title.length
                val ty = scene.sy[i] + scene.sr[i] + 40f
                again.add(i, LABEL_OTHER, 1f, scene.sx[i] - w / 2, ty - 30f, scene.sx[i] + w / 2, ty + 10f)
            }
            again.resolve(0f)
            assertEquals("zoom $zoom", kept.size, (0 until again.size).count { again.isAccepted(it) })
        }
    }

    @Test
    fun resetAndReuseGiveTheSameAnswer() {
        val p = LabelPlacer(3)
        repeat(2) {
            p.reset()
            p.add(7, LABEL_DOMAIN, 1f, 0f, 0f, 10f, 10f)
            p.add(8, LABEL_OTHER, 1f, 5f, 0f, 15f, 10f)
            p.resolve(0f)
            assertEquals(2, p.size)
            assertTrue(p.isAccepted(0)); assertFalse(p.isAccepted(1))
            assertEquals(7, p.nodeAt(0))
        }
    }

    // Double tap zoom.
    @Test
    fun doubleTapZoomsTowardTheOrb() {
        val layout = MapLayout(SampleTrees.small())
        val i = layout.indexOf("kotlin")
        val from = MapCamera(zoom = 1f)
        val to = MapCamera.doubleTapTarget(from, layout, i)
        assertEquals(MapCamera.DOUBLE_TAP_ZOOM, to.zoom, 1e-4f)
        assertEquals(layout.x[i], to.focusX, 1e-5f)
        assertEquals(layout.y[i], to.focusY, 1e-5f)
        assertEquals(layout.z[i], to.focusZ, 1e-5f)
        assertEquals(from.yaw, to.yaw, 0f)
    }

    @Test
    fun doubleTapZoomStopsAtTheMaximum() {
        val layout = MapLayout(SampleTrees.small())
        assertEquals(MapCamera.MAX_ZOOM, MapCamera.doubleTapTarget(MapCamera(zoom = 6f), layout, 0).zoom, 0f)
    }

    @Test
    fun doubleTapPutsTheOrbAtTheCentreOfTheView() {
        val layout = MapLayout(SampleTrees.generate(200))
        val scene = ProjectedScene(layout.count)
        val i = layout.indexOf("n40").takeIf { it >= 0 } ?: 7
        scene.project(layout, MapCamera.doubleTapTarget(MapCamera(), layout, i), 1000f, 1000f)
        assertEquals(500f, scene.sx[i], 0.5f)
        assertEquals(500f, scene.sy[i], 0.5f)
    }

    @Test
    fun projectOneMatchesProject() {
        val layout = MapLayout(SampleTrees.generate(200))
        val scene = ProjectedScene(layout.count)
        val cam = MapCamera(yaw = 1.1f, pitch = 0.3f, zoom = 1.7f, focusX = 0.2f)
        scene.project(layout, cam, 900f, 1200f)
        val out = FloatArray(3)
        for (i in listOf(0, 5, 50, 199)) {
            assertTrue(scene.projectOne(layout, cam, 900f, 1200f, i, out))
            assertEquals(scene.sx[i], out[0], 1e-3f)
            assertEquals(scene.sy[i], out[1], 1e-3f)
            assertEquals(scene.sr[i], out[2], 1e-3f)
        }
    }
}
