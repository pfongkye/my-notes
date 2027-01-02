package dev.pfongkye.ideas.learn.tree.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.focusable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.layout.Sector
import dev.pfongkye.ideas.learn.tree.layout.SunburstLayout
import dev.pfongkye.ideas.learn.tree.model.CalloutState
import dev.pfongkye.ideas.learn.tree.model.SkillTree
import dev.pfongkye.ideas.learn.tree.model.TapAction
import dev.pfongkye.ideas.learn.tree.model.TreeFilterIndex
import dev.pfongkye.ideas.learn.tree.model.TreeMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Paths, strokes and labels of one wheel, built once per (layout, size) and reused by every frame. */
private class WheelShapes(
    val layout: SunburstLayout,
    val tree: SkillTree,
    val radiusPx: Float,
    val gapPx: Float,
    val density: Float,
    labelPaint: Paint,
) {
    private val n = layout.sectors.size
    val base = Array(n) { Path() }
    val fill = Array(n) { Path() }
    val hasFill = BooleanArray(n)
    val decayStroke = arrayOfNulls<Stroke>(n)
    val decayRect = FloatArray(n)
    val decayStart = FloatArray(n)
    val decaySweep = FloatArray(n)
    val labels = arrayOfNulls<String>(n)
    /** True when the sector's label is drawn in full. False when it is cut off with an ellipsis or not drawn at all. */
    val labelFull = BooleanArray(n)
    val labelX = FloatArray(n)
    val labelY = FloatArray(n)
    val centerX = FloatArray(n)
    val centerY = FloatArray(n)

    init {
        for ((i, s) in layout.sectors.withIndex()) {
            val node = tree[s.id]!!
            val gapDeg = min((gapPx / (s.midR * radiusPx) * 180f / PI.toFloat()), s.sweepDeg * 0.3f)
            val start = s.startDeg + gapDeg / 2f
            val sweep = (s.sweepDeg - gapDeg).coerceIn(0.1f, 359.9f)
            val r0 = s.innerR * radiusPx + gapPx / 2f
            val r1 = s.outerR * radiusPx - gapPx / 2f
            annulus(base[i], r0, r1, start, sweep)
            if (!node.locked && node.mastery >= 0.02f) {
                annulus(fill[i], r0, r0 + (r1 - r0) * node.mastery, start, sweep)
                hasFill[i] = true
            }
            if (node.overdue) {
                val w = density * (2f + 3f * node.decay)
                decayStroke[i] = Stroke(width = w)
                decayRect[i] = r1 - density * 2f - w / 2f
                decayStart[i] = start - 90f
                decaySweep[i] = sweep
            }
            val mid = (s.midDeg - 90f) * PI.toFloat() / 180f
            val mr = s.midR * radiusPx
            centerX[i] = mr * cos(mid)
            centerY[i] = mr * sin(mid)
            // Label when the sector is wide enough to read. The text is cut to the chord of the sector.
            val chord = 2f * mr * sin(sweep / 2f * PI.toFloat() / 180f)
            // Text is horizontal: near the top or bottom the chord limits its width, at the sides the ring thickness does.
            val th = (s.midDeg * PI.toFloat() / 180f)
            val room = chord * kotlin.math.abs(cos(th)) + (r1 - r0) * kotlin.math.abs(sin(th)) - density * 8f
            if (room > density * 34f) {
                val count = labelPaint.breakText(node.title, true, room, null)
                labelFull[i] = count >= node.title.length
                labels[i] = if (labelFull[i]) node.title else node.title.take(maxOf(count - 1, 1)).trimEnd() + "\u2026"
                labelX[i] = centerX[i]
                labelY[i] = centerY[i] - (labelPaint.ascent() + labelPaint.descent()) / 2f
            }
        }
    }

    private fun annulus(p: Path, r0: Float, r1: Float, startDeg: Float, sweep: Float) {
        p.arcTo(Rect(-r1, -r1, r1, r1), startDeg - 90f, sweep, true)
        p.arcTo(Rect(-r0, -r0, r0, r0), startDeg - 90f + sweep, -sweep, false)
        p.close()
    }
}

/** Alpha of sectors and labels that do not match the active filter. */
private const val DIM_ALPHA = 0.25f

const val WHEEL_TAG = "learn_tree_wheel"

/**
 * The wheel (R35): sectors for the children of [centerId], outer rings for deeper levels. Tap a sector with children to
 * re-centre ([onRecentre]), tap a leaf to open it ([onOpenSkill]), tap the hub to go up ([onUp]).
 *
 * A sector whose label is cut off (or not drawn) is selected by the first tap and shows a callout with the full title, mastery, due cards and
 * locked state; the second tap activates it (see [CalloutState]). Sectors with a full label activate on the first tap. Mouse or stylus hover
 * and keyboard focus show the same callout. With [filterIndex] set, non-matching sectors are dimmed and matching ones get a ring.
 * [onIsolateDomain] adds the "Only this domain" action to the callout and to the TalkBack actions.
 */
@Composable
fun WheelView(
    tree: SkillTree,
    centerId: String,
    selectedId: String?,
    onRecentre: (String) -> Unit,
    onOpenSkill: (String) -> Unit,
    onUp: () -> Unit,
    motion: TreeMotion,
    modifier: Modifier = Modifier,
    maxRings: Int = 3,
    filterIndex: TreeFilterIndex? = null,
    onIsolateDomain: ((String) -> Unit)? = null,
) {
    val res = LocalResources.current
    val density = LocalDensity.current
    val layout = remember(tree, centerId, maxRings) { SunburstLayout.build(tree, centerId, maxRings) }
    val center = tree[centerId]
    val appear = remember(centerId) { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(centerId, motion.reduced) {
        appear.animateTo(1f, tween(motion.millis(350), easing = FastOutSlowInEasing))
    }
    val scheme = MaterialTheme.colorScheme
    val ringColors = remember(scheme) { arrayOf(scheme.primary, scheme.secondary, scheme.tertiary) }
    val baseColor = scheme.surfaceVariant.copy(alpha = 0.7f)
    val errorColor = scheme.error
    val selectedColor = scheme.onSurface
    val hubColor = scheme.surfaceContainerHigh
    val textColor = scheme.onSurface
    val haloColor = scheme.surface
    val textPx = with(density) { 11.sp.toPx() }
    val labelPaint = remember(textPx) { Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx; textAlign = Paint.Align.CENTER } }
    val haloPaint = remember(textPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx; textAlign = Paint.Align.CENTER; style = Paint.Style.STROKE; strokeWidth = 3f * density.density }
    }
    val hubTitlePaint = remember(textPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = textPx * 1.15f; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    }
    val onRecentreState = rememberUpdatedState(onRecentre)
    val onOpenState = rememberUpdatedState(onOpenSkill)
    val onUpState = rememberUpdatedState(onUp)
    val selectedStroke = remember { Stroke(width = 3f * density.density) }
    val matchStroke = remember { Stroke(width = 2f * density.density) }
    val matchColor = scheme.tertiary
    val sectorIndex = remember(layout) { layout.sectors.withIndex().associate { it.value.id to it.index } }
    val filtering = filterIndex?.active == true
    val sectorMatch = remember(layout, filterIndex) { BooleanArray(layout.sectors.size) { filterIndex == null || filterIndex.isMatch(layout.sectors[it].id) } }
    var callout by remember(tree, centerId) { mutableStateOf(CalloutState()) }
    val isolateLabel = stringResource(R.string.learn_tree_filter_only_domain)

    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.Center) {
        val sizeDp = minOf(maxWidth, maxHeight)
        val sizePx = with(density) { sizeDp.toPx() }
        val radiusPx = sizePx / 2f - with(density) { 4.dp.toPx() }
        val shapes = remember(layout, radiusPx, density.density, textPx) {
            WheelShapes(layout, tree, radiusPx, 2f * density.density, density.density, labelPaint)
        }
        val shapesState = rememberUpdatedState(shapes)
        val wheelDesc = stringResource(R.string.learn_tree_wheel_desc, center?.title.orEmpty(), layout.sectors.count { it.ring == 1 })
        Box(
            Modifier
                .size(sizeDp)
                .semantics { contentDescription = wheelDesc },
        ) {
            androidx.compose.foundation.Canvas(
                Modifier
                    .fillMaxSize()
                    .testTag(WHEEL_TAG)
                    .graphicsLayer {
                        val p = appear.value
                        alpha = p
                        scaleX = 0.8f + 0.2f * p
                        scaleY = 0.8f + 0.2f * p
                    }
                    .pointerInput(layout, radiusPx) {
                        detectTapGestures { o ->
                            val x = (o.x - size.width / 2f) / radiusPx
                            val y = (o.y - size.height / 2f) / radiusPx
                            val hit = layout.hitTest(x, y)
                            when {
                                hit != null -> {
                                    val full = shapesState.value.labelFull[sectorIndex.getValue(hit.id)]
                                    val (next, action) = callout.tap(hit.id, full)
                                    callout = next
                                    if (action == TapAction.ACTIVATE) {
                                        if (hit.hasChildren) onRecentreState.value(hit.id) else onOpenState.value(hit.id)
                                    }
                                }
                                layout.isHub(x, y) -> { callout = callout.tap(null, false).first; onUpState.value() }
                                else -> callout = callout.tap(null, false).first
                            }
                        }
                    }
                    // Mouse and stylus hover. Touch never hovers, so this does nothing on a finger.
                    .pointerInput(layout, radiusPx) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val c = ev.changes.firstOrNull() ?: continue
                                if (c.type == PointerType.Touch) continue
                                val id = if (ev.type == PointerEventType.Exit || c.pressed) null else layout.hitTest(
                                    (c.position.x - size.width / 2f) / radiusPx, (c.position.y - size.height / 2f) / radiusPx,
                                )?.id
                                if (ev.type == PointerEventType.Move || ev.type == PointerEventType.Enter || ev.type == PointerEventType.Exit) {
                                    if (callout.hoveredId != id) callout = callout.hover(id)
                                }
                            }
                        }
                    },
            ) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val hubR = layout.hubRadius * radiusPx - 2f * density.density
                run {
                    val canvas = drawContext.canvas
                    canvas.translate(cx, cy)
                    val sectors = layout.sectors
                    for (i in sectors.indices) {
                        val s = sectors[i]
                        val node = tree[s.id]!!
                        val dim = if (filtering && !sectorMatch[i]) DIM_ALPHA else 1f
                        val a = (if (node.locked) 0.35f else 1f) * dim
                        drawPath(shapes.base[i], baseColor, alpha = a)
                        if (shapes.hasFill[i]) drawPath(shapes.fill[i], ringColors[(s.ring - 1) % ringColors.size], alpha = a)
                        shapes.decayStroke[i]?.let { st ->
                            val rr = shapes.decayRect[i]
                            drawArc(errorColor, shapes.decayStart[i], shapes.decaySweep[i], false, Offset(-rr, -rr), Size(2f * rr, 2f * rr), style = st)
                        }
                        if (filtering && sectorMatch[i]) drawPath(shapes.base[i], matchColor, style = matchStroke)
                        if (s.id == selectedId || s.id == callout.shownId) drawPath(shapes.base[i], selectedColor, style = selectedStroke)
                    }
                    drawCircle(hubColor, hubR, Offset.Zero)
                    val nc = canvas.nativeCanvas
                    labelPaint.color = textColor.toArgb()
                    haloPaint.color = haloColor.toArgb()
                    for (i in sectors.indices) {
                        val t = shapes.labels[i] ?: continue
                        val alpha = if (filtering && !sectorMatch[i]) (255 * DIM_ALPHA).toInt() else 255
                        haloPaint.alpha = alpha
                        labelPaint.alpha = alpha
                        nc.drawText(t, shapes.labelX[i], shapes.labelY[i], haloPaint)
                        nc.drawText(t, shapes.labelX[i], shapes.labelY[i], labelPaint)
                    }
                    labelPaint.alpha = 255
                    if (center != null) {
                        hubTitlePaint.color = textColor.toArgb()
                        val room = hubR * 1.7f
                        val count = hubTitlePaint.breakText(center.title, true, room, null)
                        val title = if (count >= center.title.length) center.title else center.title.take(maxOf(count - 1, 1)) + "\u2026"
                        nc.drawText(title, 0f, -hubTitlePaint.descent() * 0.2f, hubTitlePaint)
                        labelPaint.color = textColor.toArgb()
                        nc.drawText("${center.masteryPercent}%", 0f, hubTitlePaint.textSize * 1.1f, labelPaint)
                    }
                    canvas.translate(-cx, -cy)
                }
            }
            // TalkBack: the canvas has no children, so every sector and the hub get an invisible semantics node.
            val half = with(density) { 24.dp.toPx() }
            val cxPx = sizePx / 2f
            val hubDesc = stringResource(R.string.learn_tree_hub_desc, center?.title.orEmpty())
            Box(
                Modifier
                    .offset { IntOffset((cxPx - half).roundToInt(), (cxPx - half).roundToInt()) }
                    .size(48.dp)
                    .semantics { role = Role.Button; contentDescription = hubDesc; onClick { onUp(); true } },
            )
            val openLabel = stringResource(R.string.learn_tree_action_open)
            val recentreLabel = stringResource(R.string.learn_tree_action_recentre)
            for ((i, s) in layout.sectors.withIndex()) {
                val node = tree[s.id] ?: continue
                val d = nodeDescription(res, node)
                val selectedText = if (s.id == selectedId) res.getString(R.string.learn_tree_selected) + ". " else ""
                Box(
                    Modifier
                        .offset { IntOffset((cxPx + shapes.centerX[i] - half).roundToInt(), (cxPx + shapes.centerY[i] - half).roundToInt()) }
                        .size(48.dp)
                        // Keyboard focus shows the callout. Enter or space activates at once: the full detail is already on screen.
                        .onFocusChanged { f -> callout = if (f.isFocused) callout.focus(s.id) else callout.blur(s.id) }
                        .onKeyEvent { e ->
                            val activate = e.type == KeyEventType.KeyUp && (e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.Spacebar || e.key == Key.DirectionCenter)
                            if (activate) { if (s.hasChildren) onRecentre(s.id) else onOpenSkill(s.id) }
                            activate
                        }
                        .focusable()
                        .semantics {
                            role = Role.Button
                            contentDescription = selectedText + d
                            if (s.hasChildren) onClick(recentreLabel) { onRecentre(s.id); true } else onClick(openLabel) { onOpenSkill(s.id); true }
                            if (onIsolateDomain != null) {
                                customActions = listOf(CustomAccessibilityAction(isolateLabel) { tree.domainOf(s.id)?.let { onIsolateDomain(it.id) }; true })
                            }
                        },
                )
            }
        }
        val shownId = callout.shownId
        val shownSector = shownId?.let { sectorIndex[it] }
        val shownNode = shownId?.let { tree[it] }
        if (shownSector != null && shownNode != null) {
            val s = layout.sectors[shownSector]
            val offX = (constraints.maxWidth - sizePx) / 2f
            val offY = (constraints.maxHeight - sizePx) / 2f
            val anchorR = maxOf((s.outerR - s.innerR) * radiusPx / 2f, with(density) { 12.dp.toPx() })
            val hint = if (shownId == callout.selectedId) {
                stringResource(if (s.hasChildren) R.string.learn_tree_callout_tap_recentre else R.string.learn_tree_callout_tap_open)
            } else null
            CalloutHost(
                anchor = { _, _ -> CalloutAnchor(offX + sizePx / 2f + shapes.centerX[shownSector], offY + sizePx / 2f + shapes.centerY[shownSector], anchorR) },
                modifier = Modifier.fillMaxSize(),
            ) {
                NodeCallout(
                    node = shownNode,
                    hint = hint,
                    onIsolate = if (onIsolateDomain != null && shownId == callout.selectedId) {
                        { tree.domainOf(shownId)?.let { onIsolateDomain(it.id) } }
                    } else null,
                )
            }
        }
    }
}
