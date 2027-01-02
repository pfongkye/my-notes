package dev.pfongkye.ideas.learn.tree.layout

import dev.pfongkye.ideas.learn.tree.model.SkillTree
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** World position and size of every node of the domain map. Index order is [SkillTree.nodes]. Computed once per tree. */
class MapLayout(val tree: SkillTree) {
    val count: Int = tree.size
    val x = FloatArray(count)
    val y = FloatArray(count)
    val z = FloatArray(count)
    val radius = FloatArray(count)
    val parentIndex = IntArray(count)
    private val indexOf = HashMap<String, Int>(count * 2)

    init {
        tree.nodes.forEachIndexed { i, n -> indexOf[n.id] = i }
        val domains = tree.domains
        domains.forEachIndexed { d, node ->
            val i = indexOf.getValue(node.id)
            val a = 2.0 * PI * d / domains.size
            val ring = if (domains.size == 1) 0f else DOMAIN_RING
            x[i] = (ring * cos(a)).toFloat()
            z[i] = (ring * sin(a)).toFloat()
            // Alternate heights so the domains do not lie in one plane.
            y[i] = if (d % 2 == 0) -0.12f else 0.12f
            radius[i] = DOMAIN_RADIUS
            parentIndex[i] = -1
            placeChildren(node.id, 1)
        }
    }

    private fun placeChildren(parentId: String, depth: Int) {
        val p = indexOf.getValue(parentId)
        val kids = tree.children(parentId)
        val spread = SPREAD * Math.pow(SPREAD_DECAY.toDouble(), (depth - 1).toDouble()).toFloat()
        kids.forEachIndexed { k, node ->
            val i = indexOf.getValue(node.id)
            // Fibonacci sphere: evenly spread directions, deterministic, rotated by the parent's index so siblings of different parents differ.
            val t = if (kids.size == 1) 0.5f else k / (kids.size - 1f)
            val yy = 1f - 2f * t
            val r = sqrt(1f - yy * yy)
            val phi = GOLDEN_ANGLE * k + p * 0.7f
            x[i] = x[p] + spread * r * cos(phi)
            y[i] = y[p] + spread * yy
            z[i] = z[p] + spread * r * sin(phi)
            radius[i] = DOMAIN_RADIUS * Math.pow(RADIUS_DECAY.toDouble(), depth.toDouble()).toFloat()
            parentIndex[i] = p
            placeChildren(node.id, depth + 1)
        }
    }

    fun indexOf(id: String): Int = indexOf[id] ?: -1

    companion object {
        const val DOMAIN_RING = 1.0f
        const val DOMAIN_RADIUS = 0.2f
        const val SPREAD = 0.55f
        const val SPREAD_DECAY = 0.55f
        const val RADIUS_DECAY = 0.62f
        private const val GOLDEN_ANGLE = 2.3999632f
    }
}

/**
 * Camera of the map. Angles in radians. The camera looks at ([focusX], [focusY], [focusZ]) from [distance] away.
 * Moving the focus (pan) shifts near layers more than far layers on screen, which gives the parallax.
 */
data class MapCamera(
    val yaw: Float = 0.5f,
    val pitch: Float = -0.35f,
    val zoom: Float = 1f,
    val focusX: Float = 0f,
    val focusY: Float = 0f,
    val focusZ: Float = 0f,
) {
    fun rotated(dYaw: Float, dPitch: Float) =
        copy(yaw = yaw + dYaw, pitch = (pitch + dPitch).coerceIn(-MAX_PITCH, MAX_PITCH))

    fun zoomed(factor: Float) = copy(zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM))

    /** Moves the focus so the content follows a drag of ([dxPx], [dyPx]) px, in a view whose shorter side is [viewMinPx]. */
    fun panned(dxPx: Float, dyPx: Float, viewMinPx: Float): MapCamera {
        val k = DISTANCE / (FOCAL * viewMinPx / 2f * zoom)
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        // Inverse of the view rotation applied to (-dx, -dy, 0).
        val vx = -dxPx * k
        val vy = -dyPx * k
        val x1 = vx
        val y1 = vy * cp
        val z1 = -vy * sp
        return copy(
            focusX = focusX + x1 * cy - z1 * sy,
            focusY = focusY + y1,
            focusZ = focusZ + x1 * sy + z1 * cy,
        )
    }

    companion object {
        const val DISTANCE = 3f
        const val FOCAL = 1.4f
        const val NEAR = 0.2f
        const val MIN_ZOOM = 0.4f
        const val MAX_ZOOM = 8f
        const val MAX_PITCH = 1.3f

        fun lerp(a: MapCamera, b: MapCamera, t: Float) = MapCamera(
            a.yaw + (b.yaw - a.yaw) * t,
            a.pitch + (b.pitch - a.pitch) * t,
            a.zoom + (b.zoom - a.zoom) * t,
            a.focusX + (b.focusX - a.focusX) * t,
            a.focusY + (b.focusY - a.focusY) * t,
            a.focusZ + (b.focusZ - a.focusZ) * t,
        )

        /** The camera that looks at node [index] closely. The fly-in animation goes from the current camera to this one. */
        fun flyTarget(from: MapCamera, layout: MapLayout, index: Int): MapCamera =
            from.copy(
                zoom = (from.zoom * FLY_ZOOM).coerceAtMost(MAX_ZOOM * 2),
                focusX = layout.x[index], focusY = layout.y[index], focusZ = layout.z[index],
            )

        const val FLY_ZOOM = 3.5f

        /** Zoom factor of a double tap. */
        const val DOUBLE_TAP_ZOOM = 2f

        /** Camera after a double tap on node [index]: zoomed in by [DOUBLE_TAP_ZOOM] (up to [MAX_ZOOM]) and centred on that node. */
        fun doubleTapTarget(from: MapCamera, layout: MapLayout, index: Int): MapCamera =
            from.copy(
                zoom = (from.zoom * DOUBLE_TAP_ZOOM).coerceAtMost(MAX_ZOOM),
                focusX = layout.x[index], focusY = layout.y[index], focusZ = layout.z[index],
            )
    }
}

/**
 * Projected nodes of one frame. Arrays are reused between frames, so projecting allocates nothing.
 * [order] holds node indices sorted far to near; drawing walks it forward, hit testing walks it backward.
 */
class ProjectedScene(capacity: Int) {
    val sx = FloatArray(capacity)
    val sy = FloatArray(capacity)
    /** Screen radius in px. */
    val sr = FloatArray(capacity)
    /** Distance from the camera. Bigger is farther. */
    val depth = FloatArray(capacity)
    val visible = BooleanArray(capacity)
    val order = IntArray(capacity) { it }
    var count = 0
        private set

    /** Scale factor of the closest and farthest visible node, for fading by depth. */
    var nearDepth = 0f; private set
    var farDepth = 1f; private set

    /**
     * Projects every node of [layout] with [camera] into a view of [width] x [height] px. A node at the focus distance
     * covers `FOCAL / DISTANCE * min(width, height) / 2 * zoom` px per world unit.
     */
    fun project(layout: MapLayout, camera: MapCamera, width: Float, height: Float) {
        count = layout.count
        val cx = width / 2f
        val cy = height / 2f
        val unit = minOf(width, height) / 2f * camera.zoom
        val cyaw = cos(camera.yaw); val syaw = sin(camera.yaw)
        val cp = cos(camera.pitch); val sp = sin(camera.pitch)
        var near = Float.MAX_VALUE
        var far = 0f
        for (i in 0 until count) {
            val dx = layout.x[i] - camera.focusX
            val dy = layout.y[i] - camera.focusY
            val dz = layout.z[i] - camera.focusZ
            val x1 = dx * cyaw + dz * syaw
            val z1 = -dx * syaw + dz * cyaw
            val y2 = dy * cp - z1 * sp
            val z2 = dy * sp + z1 * cp
            val zc = z2 + MapCamera.DISTANCE
            if (zc <= MapCamera.NEAR) {
                visible[i] = false
                depth[i] = zc
                continue
            }
            visible[i] = true
            val s = MapCamera.FOCAL / zc * unit
            sx[i] = cx + x1 * s
            sy[i] = cy + y2 * s
            sr[i] = layout.radius[i] * s
            depth[i] = zc
            if (zc < near) near = zc
            if (zc > far) far = zc
        }
        nearDepth = if (near == Float.MAX_VALUE) 0f else near
        farDepth = far
        sortByDepth()
    }

    /** Screen position and radius of node [i] for [camera], written to [out] (x, y, radius). False when the node is behind the camera. Allocation free. */
    fun projectOne(layout: MapLayout, camera: MapCamera, width: Float, height: Float, i: Int, out: FloatArray): Boolean {
        val unit = minOf(width, height) / 2f * camera.zoom
        val dx = layout.x[i] - camera.focusX
        val dy = layout.y[i] - camera.focusY
        val dz = layout.z[i] - camera.focusZ
        val cyaw = cos(camera.yaw); val syaw = sin(camera.yaw)
        val cp = cos(camera.pitch); val sp = sin(camera.pitch)
        val x1 = dx * cyaw + dz * syaw
        val z1 = -dx * syaw + dz * cyaw
        val y2 = dy * cp - z1 * sp
        val zc = dy * sp + z1 * cp + MapCamera.DISTANCE
        if (zc <= MapCamera.NEAR) return false
        val s = MapCamera.FOCAL / zc * unit
        out[0] = width / 2f + x1 * s
        out[1] = height / 2f + y2 * s
        out[2] = layout.radius[i] * s
        return true
    }

    /** Insertion sort, far first. The previous order is almost right after a small camera move, so this is close to linear. */
    private fun sortByDepth() {
        for (i in 1 until count) {
            val v = order[i]
            val d = depth[v]
            var j = i - 1
            while (j >= 0 && depth[order[j]] < d) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = v
        }
    }

    /** Index of the frontmost node under ([px], [py]) with [slop] extra px of touch radius, or -1. */
    fun hitTest(px: Float, py: Float, slop: Float = 0f): Int {
        for (k in count - 1 downTo 0) {
            val i = order[k]
            if (!visible[i]) continue
            val dx = px - sx[i]
            val dy = py - sy[i]
            val r = sr[i] + slop
            if (dx * dx + dy * dy <= r * r) return i
        }
        return -1
    }

    /** 0 at the nearest node, 1 at the farthest. */
    fun depthFraction(i: Int): Float =
        if (farDepth - nearDepth < 1e-4f) 0f else ((depth[i] - nearDepth) / (farDepth - nearDepth)).coerceIn(0f, 1f)
}
