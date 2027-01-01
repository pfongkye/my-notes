package dev.pfongkye.ideas.learn.tree

import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.layout.MapLayout
import dev.pfongkye.ideas.learn.tree.layout.ProjectedScene
import dev.pfongkye.ideas.learn.tree.model.SampleTrees
import dev.pfongkye.ideas.learn.tree.model.SkillNode
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapProjectionTest {
    /** Two domains on the camera axis: "near" in front of "far". */
    private fun twoOrbs(): Pair<MapLayout, MapCamera> {
        val tree = SkillTree(listOf(SkillNode("near", null, "Near", 0.5f), SkillNode("far", null, "Far", 0.5f)))
        val layout = MapLayout(tree)
        // Place both on the view axis, 0.5 in front and 0.5 behind the focus.
        layout.x[0] = 0f; layout.y[0] = 0f; layout.z[0] = -0.5f
        layout.x[1] = 0f; layout.y[1] = 0f; layout.z[1] = 0.5f
        return layout to MapCamera(yaw = 0f, pitch = 0f)
    }

    @Test
    fun nearOrbIsLargerAndFarOrbIsSmaller() {
        val (layout, cam) = twoOrbs()
        val s = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        assertTrue(s.depth[0] < s.depth[1])
        assertTrue(s.sr[0] > s.sr[1])
        // Depth scaling follows FOCAL / distance.
        assertEquals(s.sr[0] / s.sr[1], (MapCamera.DISTANCE + 0.5f) / (MapCamera.DISTANCE - 0.5f), 1e-4f)
        assertEquals(500f, s.sx[0], 0.01f)
    }

    @Test
    fun drawOrderIsFarToNear() {
        val (layout, cam) = twoOrbs()
        val s = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        assertEquals(listOf(1, 0), s.order.toList())
    }

    @Test
    fun sortingHoldsOnAFullTree() {
        val layout = MapLayout(SampleTrees.generate(200))
        val s = ProjectedScene(layout.count)
        var cam = MapCamera()
        repeat(20) { s.project(layout, cam, 1080f, 1920f); cam = cam.rotated(0.3f, 0.05f) }
        for (k in 1 until s.count) assertTrue(s.depth[s.order[k - 1]] >= s.depth[s.order[k]])
        assertEquals(200, s.order.toSet().size)
    }

    @Test
    fun hitTestPicksTheFrontmostOverlappingOrb() {
        val (layout, cam) = twoOrbs()
        val s = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        // Both project to the centre and overlap there: the near one wins.
        assertEquals(0, s.hitTest(500f, 500f))
        // Only the far one is not reachable where the near one covers it, far-only points do not exist here, so shrink the near orb.
        layout.radius[0] = 0.02f
        s.project(layout, cam, 1000f, 1000f)
        assertEquals(0, s.hitTest(500f, 500f))
        val farOnly = 500f + s.sr[0] + (s.sr[1] - s.sr[0]) / 2f
        assertEquals(1, s.hitTest(farOnly, 500f))
        assertEquals(-1, s.hitTest(0f, 0f))
    }

    @Test
    fun hitTestSlopWidensTheTarget() {
        val (layout, cam) = twoOrbs()
        val s = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        val outside = 500f + s.sr[0] + 5f
        assertEquals(-1, s.hitTest(outside, 500f, 0f))
        assertEquals(0, s.hitTest(outside, 500f, 10f))
    }

    @Test
    fun nodesBehindTheCameraAreNotVisible() {
        val (layout, cam) = twoOrbs()
        layout.z[0] = -MapCamera.DISTANCE - 1f
        val s = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        assertFalse(s.visible[0])
        assertEquals(1, s.hitTest(500f, 500f))
        assertTrue(s.visible[1])
    }

    @Test
    fun zoomScalesOrbsAndYawMovesThem() {
        val (layout, cam) = twoOrbs()
        val a = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        val b = ProjectedScene(2).apply { project(layout, cam.zoomed(2f), 1000f, 1000f) }
        assertEquals(a.sr[0] * 2f, b.sr[0], 1e-3f)
        val c = ProjectedScene(2).apply { project(layout, cam.rotated(0.4f, 0f), 1000f, 1000f) }
        // A yaw moves the near orb sideways and the far orb the opposite way: parallax.
        assertTrue(c.sx[0] < 500f)
        assertTrue(c.sx[1] > 500f)
    }

    @Test
    fun panMovesNearLayersMoreThanFarLayers() {
        val (layout, cam) = twoOrbs()
        val before = ProjectedScene(2).apply { project(layout, cam, 1000f, 1000f) }
        val after = ProjectedScene(2).apply { project(layout, cam.panned(100f, 0f, 1000f), 1000f, 1000f) }
        val nearMove = after.sx[0] - before.sx[0]
        val farMove = after.sx[1] - before.sx[1]
        assertTrue("content follows the finger", nearMove > 0f && farMove > 0f)
        assertTrue("near layer shifts more", nearMove > farMove)
        // The point at the focus distance follows the finger exactly.
        val mid = MapLayout(SkillTree(listOf(SkillNode("m", null, "M", 0f)))).also { it.x[0] = 0f; it.y[0] = 0f; it.z[0] = 0f }
        val p = ProjectedScene(1).apply { project(mid, cam.panned(100f, 0f, 1000f), 1000f, 1000f) }
        assertEquals(600f, p.sx[0], 0.5f)
    }

    @Test
    fun pitchIsClamped() {
        val cam = MapCamera().rotated(0f, 100f)
        assertEquals(MapCamera.MAX_PITCH, cam.pitch, 1e-6f)
        assertEquals(MapCamera.MAX_ZOOM, MapCamera().zoomed(1000f).zoom, 1e-6f)
        assertEquals(MapCamera.MIN_ZOOM, MapCamera().zoomed(0.0001f).zoom, 1e-6f)
    }

    @Test
    fun flyTargetCentresTheNodeAndZoomsIn() {
        val layout = MapLayout(SampleTrees.small())
        val i = layout.indexOf("ai")
        val start = MapCamera()
        val end = MapCamera.flyTarget(start, layout, i)
        val s = ProjectedScene(layout.count).apply { project(layout, end, 1000f, 1000f) }
        assertEquals(500f, s.sx[i], 0.01f)
        assertEquals(500f, s.sy[i], 0.01f)
        assertTrue(end.zoom > start.zoom)
        val mid = MapCamera.lerp(start, end, 0.5f)
        assertEquals((start.zoom + end.zoom) / 2f, mid.zoom, 1e-5f)
        assertEquals(start, MapCamera.lerp(start, end, 0f))
        assertEquals(end, MapCamera.lerp(start, end, 1f))
    }

    @Test
    fun layoutHasOnePositionPerNodeAndChildrenNearTheirParent() {
        val tree = SampleTrees.generate(200)
        val l = MapLayout(tree)
        assertEquals(200, l.count)
        for (i in 0 until l.count) {
            val p = l.parentIndex[i]
            if (p < 0) continue
            val d = Math.sqrt(((l.x[i] - l.x[p]).let { it * it } + (l.y[i] - l.y[p]).let { it * it } + (l.z[i] - l.z[p]).let { it * it }).toDouble())
            assertTrue(d <= MapLayout.SPREAD + 1e-4)
            assertTrue(l.radius[i] < l.radius[p])
        }
    }

    @Test
    fun projectingTwoHundredNodesReusesArrays() {
        val layout = MapLayout(SampleTrees.generate(200))
        val s = ProjectedScene(layout.count)
        s.project(layout, MapCamera(), 1080f, 1920f)
        assertEquals(200, s.count)
        assertTrue((0 until s.count).all { s.visible[it] })
    }
}
