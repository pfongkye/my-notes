package dev.pfongkye.ideas.learn.tree.ui

import android.graphics.Paint
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.layout.MapCamera
import dev.pfongkye.ideas.learn.tree.layout.MapLayout
import dev.pfongkye.ideas.learn.tree.layout.ProjectedScene
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import kotlinx.coroutines.launch
import kotlin.math.hypot

/** Camera of the map as observable state. Survives rotation through [Saver]. */
@Stable
class MapCameraState(initial: MapCamera = MapCamera()) {
    var camera by mutableStateOf(initial)

    companion object {
        val Saver: Saver<MapCameraState, Any> = listSaver(
            save = { c -> c.camera.let { listOf(it.yaw, it.pitch, it.zoom, it.focusX, it.focusY, it.focusZ) } },
            restore = { MapCameraState(MapCamera(it[0], it[1], it[2], it[3], it[4], it[5])) },
        )
    }
}

@Composable
fun rememberMapCameraState(): MapCameraState = rememberSaveable(saver = MapCameraState.Saver) { MapCameraState() }

private const val ROTATE_RAD_PER_PX = 0.006f
private const val FLY_MILLIS = 700

/**
 * The domain map (R36): every node is an orb projected with perspective. Domains are large, their descendants orbit around them.
 * Drag rotates, two fingers pan and pinch zooms. Tapping an orb (or setting [flyRequest]) flies the camera to it, then calls [onOpenNode].
 * With [TreeMotion.reduced] the fly-in is skipped and [onOpenNode] runs at once.
 */
@Composable
fun DomainMapView(
    tree: SkillTree,
    cameraState: MapCameraState,
    selectedId: String?,
    onOpenNode: (String) -> Unit,
    onOpenList: () -> Unit,
    motion: TreeMotion,
    modifier: Modifier = Modifier,
    flyRequest: String? = null,
) {
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val layout = remember(tree) { MapLayout(tree) }
    val scene = remember(layout) { ProjectedScene(layout.count) }
    val scope = rememberCoroutineScope()
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) {
        listOf(scheme.primary, scheme.tertiary, scheme.secondary, scheme.error, scheme.inversePrimary, scheme.outline)
    }
    // One gradient per palette colour, defined in unit space (centre 0,0, radius 1) and drawn through a canvas transform.
    val brushes = remember(palette) {
        palette.map { c ->
            Brush.radialGradient(
                colors = listOf(lighten(c, 0.55f), c, darken(c, 0.45f)),
                center = Offset(-0.35f, -0.4f),
                radius = 1.7f,
            )
        }
    }
    val linkColor = scheme.onSurface.copy(alpha = 0.35f)
    val trackColor = Color.White.copy(alpha = 0.3f)
    val xpColor = scheme.onSurface
    val selectedColor = scheme.onSurface
    val textPx = with(density) { 12.sp.toPx() }
    val textPaint = remember(textPx) { Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx; textAlign = Paint.Align.CENTER } }
    val haloPaint = remember(textPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx; textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeWidth = 3f * density.density }
    }
    val xpStroke = remember { Stroke(width = 0.16f) }
    val selStroke = remember { Stroke(width = 0.12f) }
    val minLabelPx = 20f * density.density
    val slopPx = 8f * density.density
    var flying by remember { mutableStateOf(false) }
    val onOpenState = rememberUpdatedState(onOpenNode)
    val motionState = rememberUpdatedState(motion)

    suspend fun flyTo(id: String) {
        val idx = layout.indexOf(id)
        if (idx < 0 || flying) return
        val start = cameraState.camera
        val ms = motionState.value.millis(FLY_MILLIS)
        if (ms > 0) {
            flying = true
            val end = MapCamera.flyTarget(start, layout, idx)
            try {
                animate(0f, 1f, animationSpec = tween(ms, easing = FastOutSlowInEasing)) { t, _ ->
                    cameraState.camera = MapCamera.lerp(start, end, t)
                }
            } finally {
                flying = false
            }
            cameraState.camera = start
        }
        onOpenState.value(id)
    }

    LaunchedEffect(flyRequest) { if (flyRequest != null) flyTo(flyRequest) }

    val mapDesc = stringResource(R.string.learn_tree_map_desc, tree.size)
    val listLabel = stringResource(R.string.learn_tree_action_list)
    val jumpLabels = tree.domains.map { stringResource(R.string.learn_tree_jump_to, it.title) }

    Canvas(
        modifier
            .semantics {
                contentDescription = mapDesc
                customActions = buildList {
                    add(CustomAccessibilityAction(listLabel) { onOpenList(); true })
                    tree.domains.forEachIndexed { i, d -> add(CustomAccessibilityAction(jumpLabels[i]) { scope.launch { flyTo(d.id) }; true }) }
                }
            }
            .pointerInput(layout) {
                detectTapGestures { o ->
                    if (flying) return@detectTapGestures
                    val i = scene.hitTest(o.x, o.y, slopPx)
                    if (i >= 0) scope.launch { flyTo(tree.nodes[i].id) }
                }
            }
            .pointerInput(layout) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var moved = 0f
                    do {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.count { it.pressed }
                        val pan = ev.calculatePan()
                        moved += hypot(pan.x, pan.y)
                        if (moved > touchSlop && !flying && pressed > 0) {
                            val minSide = minOf(size.width, size.height).toFloat()
                            val cam = cameraState.camera
                            cameraState.camera = if (pressed >= 2) {
                                cam.zoomed(ev.calculateZoom()).panned(pan.x, pan.y, minSide)
                            } else {
                                cam.rotated(-pan.x * ROTATE_RAD_PER_PX, pan.y * ROTATE_RAD_PER_PX)
                            }
                            ev.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (ev.changes.any { it.pressed && !it.changedToUp() })
                }
            },
    ) {
        scene.project(layout, cameraState.camera, size.width, size.height)
        val canvas = drawContext.canvas
        val tree = layout.tree
        // Links first, far to near, so orbs cover them.
        for (k in 0 until scene.count) {
            val i = scene.order[k]
            val p = layout.parentIndex[i]
            if (p < 0 || !scene.visible[i] || !scene.visible[p]) continue
            val fade = 1f - 0.6f * scene.depthFraction(i)
            drawLine(linkColor, Offset(scene.sx[p], scene.sy[p]), Offset(scene.sx[i], scene.sy[i]), strokeWidth = density.density, alpha = fade)
        }
        for (k in 0 until scene.count) {
            val i = scene.order[k]
            if (!scene.visible[i]) continue
            val r = scene.sr[i]
            val x = scene.sx[i]
            val y = scene.sy[i]
            if (r < 0.5f || x + r < 0f || y + r < 0f || x - r > size.width || y - r > size.height) continue
            val node = tree.nodes[i]
            val fade = 1f - 0.55f * scene.depthFraction(i)
            val a = if (node.locked) fade * 0.4f else fade
            canvas.save()
            canvas.translate(x, y)
            canvas.scale(r, r)
            drawCircle(brushes[domainIndex(layout, i) % brushes.size], 1f, Offset.Zero, alpha = a)
            drawArc(trackColor, 0f, 360f, false, Offset(-1.2f, -1.2f), Size(2.4f, 2.4f), alpha = a, style = xpStroke)
            if (node.mastery > 0f) {
                drawArc(xpColor, -90f, 360f * node.mastery, false, Offset(-1.2f, -1.2f), Size(2.4f, 2.4f), alpha = a, style = xpStroke)
            }
            if (node.id == selectedId) drawCircle(selectedColor, 1.45f, Offset.Zero, style = selStroke)
            canvas.restore()
        }
        val nc = canvas.nativeCanvas
        textPaint.color = scheme.onSurface.toArgb()
        haloPaint.color = scheme.surface.toArgb()
        for (k in 0 until scene.count) {
            val i = scene.order[k]
            if (!scene.visible[i]) continue
            val r = scene.sr[i]
            if (layout.parentIndex[i] >= 0 && r < minLabelPx) continue
            if (scene.sx[i] < 0f || scene.sx[i] > size.width || scene.sy[i] < 0f || scene.sy[i] > size.height) continue
            val t = tree.nodes[i].title
            val ty = scene.sy[i] + r + textPx * 1.5f
            nc.drawText(t, scene.sx[i], ty, haloPaint)
            nc.drawText(t, scene.sx[i], ty, textPaint)
        }
    }
}

/** Index of the domain that owns node [i], used to pick the orb colour. Cached by walking parent indices (shallow). */
private fun domainIndex(layout: MapLayout, i: Int): Int {
    var cur = i
    while (layout.parentIndex[cur] >= 0) cur = layout.parentIndex[cur]
    return cur
}

private fun lighten(c: Color, f: Float) = Color(c.red + (1f - c.red) * f, c.green + (1f - c.green) * f, c.blue + (1f - c.blue) * f, c.alpha)
private fun darken(c: Color, f: Float) = Color(c.red * (1f - f), c.green * (1f - f), c.blue * (1f - f), c.alpha)
