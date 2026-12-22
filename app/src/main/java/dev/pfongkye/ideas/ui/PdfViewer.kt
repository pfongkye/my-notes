package dev.pfongkye.ideas.ui

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.ViewerMath
import dev.pfongkye.ideas.pdf.ViewerMath.ViewPosition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt

/** A touch in page terms: which page and where, in page points. */
class PageTouch(val page: Int, val x: Float, val y: Float, val pxPerPt: Float)

/**
 * The zoom, pan and scroll of the page viewer. Vertical scroll stays with the [LazyListState] (so fling works),
 * zoom and the horizontal pan are kept here. The math is in [ViewerMath]. Everything the user can do to the view
 * goes through this class, so the page indicator, the slider and the zoom buttons share one source of truth.
 */
@Stable
class ViewerController(val lazy: LazyListState, private val initial: ViewPosition) {
    var zoom by mutableFloatStateOf(ViewerMath.clampZoom(initial.zoom))
        private set
    var panX by mutableFloatStateOf(0f)
        private set
    var viewportW by mutableFloatStateOf(0f)
        private set
    var viewportH by mutableFloatStateOf(0f)
        private set
    var currentPage by mutableIntStateOf(initial.page)
        private set

    /** 0 at the top of the document, 1 at the end, for the page slider. */
    var scrollFraction by mutableFloatStateOf(0f)
        private set

    var sizes: List<PageSize> = emptyList()
    var gapPx: Float = 0f

    /** Called with the view position after each change, to save it. */
    var onPosition: (ViewPosition) -> Unit = {}

    private var restored = false

    /** A scroll requested but not yet laid out. Several pinch events can arrive before the next layout. */
    private var pendingScroll: Float? = null

    private fun heights() = ViewerMath.pageHeights(sizes, viewportW, zoom)

    private fun scrollY(): Float = pendingScroll ?: run {
        val h = heights()
        ViewerMath.absoluteY(lazy.firstVisibleItemIndex, lazy.firstVisibleItemScrollOffset.toFloat(), h, gapPx)
    }

    private fun setScroll(y: Float) {
        val h = heights()
        val clamped = y.coerceIn(0f, ViewerMath.maxScroll(h, gapPx, viewportH))
        pendingScroll = clamped
        val at = ViewerMath.locate(clamped, h, gapPx)
        lazy.requestScrollToItem(at.page, at.offset.roundToInt().coerceAtLeast(0))
    }

    /** Sets the viewer size. The first call applies the remembered position (rotation, process death). */
    fun onViewport(w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val changed = w != viewportW || h != viewportH
        val oldPosition = if (restored && changed) position() else null
        viewportW = w
        viewportH = h
        if (!restored || oldPosition != null) {
            val view = ViewerMath.fromPosition(oldPosition ?: initial, sizes, w, h, gapPx)
            zoom = view.zoom
            panX = view.panX
            setScroll(view.scrollY)
            restored = true
        }
    }

    /** Called when the list scrolled or laid out, to refresh the indicator and save the position. */
    fun onScrolled() {
        if (!restored) return
        pendingScroll = null
        val h = heights()
        val y = scrollY()
        currentPage = ViewerMath.currentPage(y, viewportH, h, gapPx)
        scrollFraction = ViewerMath.scrollFraction(y, h, gapPx, viewportH)
        onPosition(position())
    }

    fun position(): ViewPosition =
        ViewerMath.toPosition(ViewerMath.View(zoom, panX, scrollY()), sizes, viewportW, gapPx)

    fun zoomAbout(newZoom: Float, fx: Float, fy: Float) {
        if (viewportW <= 0f) return
        val v = ViewerMath.zoomAbout(sizes, viewportW, viewportH, gapPx, ViewerMath.View(zoom, panX, scrollY()), newZoom, fx, fy)
        zoom = v.zoom
        panX = v.panX
        setScroll(v.scrollY)
        onPosition(position())
    }

    /** Zooms around the middle of the viewer, for the zoom buttons. */
    fun zoomCentered(newZoom: Float) = zoomAbout(newZoom, viewportW / 2, viewportH / 2)

    fun doubleTap(fx: Float, fy: Float) = zoomAbout(ViewerMath.doubleTapZoom(zoom), fx, fy)

    /** Scrolls the document by [dy] pixels (positive goes down), clamped. */
    fun scrollBy(dy: Float) {
        if (viewportW <= 0f || dy == 0f || !dy.isFinite()) return
        setScroll(scrollY() + dy)
    }

    fun panBy(dx: Float) {
        panX = ViewerMath.panBy(ViewerMath.View(zoom, panX, 0f), dx, viewportW).panX
    }

    fun scrollToPage(page: Int) {
        if (sizes.isEmpty()) return
        val target = page.coerceIn(0, sizes.lastIndex)
        setScroll(ViewerMath.scrollForPage(target, heights(), gapPx, viewportH))
        currentPage = target
    }

    fun scrollToFraction(fraction: Float) {
        setScroll(ViewerMath.scrollForFraction(fraction, heights(), gapPx, viewportH))
        scrollFraction = fraction.coerceIn(0f, 1f)
    }

    /**
     * Where a rectangle of page [page], in page points, is in the viewer in pixels, or null before the first layout.
     * Reads the scroll state, so a composable calling it follows scrolling, zooming and panning.
     */
    fun pageRectToViewport(page: Int, left: Float, top: Float, right: Float, bottom: Float): androidx.compose.ui.geometry.Rect? {
        if (sizes.isEmpty() || viewportW <= 0f || page !in sizes.indices) return null
        val h = heights()
        val pageTop = ViewerMath.absoluteY(page, 0f, h, gapPx) - scrollY()
        val k = ViewerMath.pxPerPoint(viewportW, zoom, sizes[page].width)
        return androidx.compose.ui.geometry.Rect(panX + left * k, pageTop + top * k, panX + right * k, pageTop + bottom * k)
    }

    private fun view() = ViewerMath.View(zoom, panX, scrollY())

    /** The page and page point under a viewer pixel, or null in the gap between pages. */
    fun touchAt(x: Float, y: Float): PageTouch? =
        ViewerMath.screenToPage(sizes, viewportW, gapPx, view(), x, y)?.let { PageTouch(it.page, it.x, it.y, it.pxPerPt) }

    /** The point of [page] under a viewer pixel, also outside the page: a stroke goes on after leaving it. */
    fun pagePointAt(page: Int, x: Float, y: Float): PageTouch? =
        ViewerMath.screenToPagePoint(sizes, viewportW, gapPx, view(), page, x, y)?.let { PageTouch(it.page, it.x, it.y, it.pxPerPt) }
}

/** What the viewer gesture handler needs from the editor, read at the time of each gesture. */
class ViewerCallbacks(
    /** A touch lands on the selected item or its handles: dragging then moves it instead of scrolling. */
    val onSelectedItem: (PageTouch) -> Boolean,
    /** A tap on [PageTouch], resolved by the editor: select, place, open a field or clear the selection. */
    val onTap: (PageTouch) -> Unit,
    /** True when a tap does something at once (a tool is armed or an item is hit), so no double-tap wait. */
    val tapIsImmediate: (PageTouch) -> Boolean,
    val onBeginMove: () -> Unit,
    val onMove: (dxPts: Float, dyPts: Float) -> Unit,
    /** A touch lands on the resize handle of the selected item (a signature). Dragging it resizes instead of moving. */
    val onHandle: (PageTouch) -> Boolean = { false },
    val onResizeDrag: (dxPts: Float, dyPts: Float) -> Unit = { _, _ -> },
    /** True when a pinch that starts on the selected item scales it instead of zooming the page. */
    val canPinchItem: () -> Boolean = { false },
    val onPinchItem: (factor: Float) -> Unit = {},
    /** The pen is armed: one finger draws (or erases) and two fingers scroll and zoom. */
    val penArmed: () -> Boolean = { false },
    val onPenDown: (PageTouch) -> Unit = {},
    val onPenMove: (PageTouch) -> Unit = {},
    /** The only finger lifted: the stroke is complete. */
    val onPenEnd: () -> Unit = {},
    /** A second finger arrived: the stroke is dropped, so a pinch leaves no dot. */
    val onPenCancel: () -> Unit = {},
)

/**
 * One handler for the whole viewer, not one per page. One finger: a drag that starts on the selected item moves it
 * and is consumed, so the page under it does not scroll. Any other one-finger drag is left to the list (vertical
 * scroll with fling) and this handler adds the horizontal pan when zoomed. Two fingers pinch zoom and pan. A tap
 * goes to [ViewerCallbacks.onTap], a double tap zooms in on the spot and back to fit width.
 */
suspend fun PointerInputScope.viewerGestures(controller: ViewerController, callbacks: () -> ViewerCallbacks, slop: Float, doubleTapMs: Long) {
    awaitEachGesture {
        // A touch that arrives while waiting for a double tap, and is not one, starts the next gesture at once.
        var carried: PointerInputChange? = null
        try {
            do {
                carried = oneGesture(carried, controller, callbacks, slop, doubleTapMs)
            } while (carried != null)
        } catch (e: CancellationException) {
            // Rotation or leaving the screen in the middle of a stroke: the half-drawn stroke must not stay on screen.
            callbacks().onPenCancel()
            throw e
        }
    }
}

/** One gesture, from [firstDown] (or the next touch when null). Returns a touch that was read ahead and is still to handle. */
private suspend fun AwaitPointerEventScope.oneGesture(
    firstDown: PointerInputChange?,
    controller: ViewerController,
    callbacks: () -> ViewerCallbacks,
    slop: Float,
    doubleTapMs: Long,
): PointerInputChange? {
    val down = firstDown ?: awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val cb = callbacks()
    val start = controller.touchAt(down.position.x, down.position.y)
    // With the pen armed a touch on a page draws: it is consumed so the list does not scroll under it.
    val penning = start != null && cb.penArmed()
    val onHandle = !penning && start != null && cb.onHandle(start)
    val onSelected = !penning && (onHandle || (start != null && cb.onSelectedItem(start)))
    var pinchBegun = false
    var total = androidx.compose.ui.geometry.Offset.Zero
    var outcome = ViewerMath.Gesture.PENDING
    var pinched = false
    var last = down.position
    if (penning && start != null) {
        down.consume()
        cb.onPenDown(start)
    }
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pressed = event.changes.count { it.pressed }
        val navigate = if (penning) ViewerMath.penRole(pressed, pinched) == ViewerMath.PenRole.NAVIGATE && pressed >= 1
        else pressed >= 2 || pinched && pressed >= 1
        if (navigate) {
            if (penning && !pinched) cb.onPenCancel()
            pinched = true
            if (pressed >= 2) {
                val zoomChange = event.calculateZoom()
                val centroid = event.calculateCentroid()
                if (onSelected && cb.canPinchItem()) {
                    // A pinch that started on the selected signature scales it, with the aspect ratio locked.
                    if (!pinchBegun) { pinchBegun = true; cb.onBeginMove() }
                    if (zoomChange != 1f && zoomChange.isFinite()) cb.onPinchItem(zoomChange)
                } else {
                    if (zoomChange != 1f && centroid.isSpecified()) controller.zoomAbout(controller.zoom * zoomChange, centroid.x, centroid.y)
                    val pan = event.changes.fold(androidx.compose.ui.geometry.Offset.Zero) { acc, c -> acc + c.positionChange() } / pressed.toFloat()
                    controller.panBy(pan.x)
                    // The two fingers are consumed here, so the list cannot scroll by itself: this handler moves it.
                    controller.scrollBy(-pan.y)
                }
            }
            event.changes.forEach { it.consume() }
            continue
        }
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        if (penning && start != null) {
            if (pinched) continue
            change.consume()
            controller.pagePointAt(start.page, change.position.x, change.position.y)?.let(cb.onPenMove)
            continue
        }
        val delta = change.positionChange()
        total += delta
        last = change.position
        if (outcome == ViewerMath.Gesture.PENDING) {
            outcome = ViewerMath.classify(total.x, total.y, slop, onSelected, released = false)
            if (outcome == ViewerMath.Gesture.DRAG_ITEM && start != null) {
                cb.onBeginMove()
                if (onHandle) cb.onResizeDrag(total.x / start.pxPerPt, total.y / start.pxPerPt)
                else cb.onMove(total.x / start.pxPerPt, total.y / start.pxPerPt)
                change.consume()
            } else if (outcome == ViewerMath.Gesture.SCROLL) {
                controller.panBy(total.x)
            }
        } else if (outcome == ViewerMath.Gesture.DRAG_ITEM && start != null) {
            if (onHandle) cb.onResizeDrag(delta.x / start.pxPerPt, delta.y / start.pxPerPt)
            else cb.onMove(delta.x / start.pxPerPt, delta.y / start.pxPerPt)
            change.consume()
        } else if (outcome == ViewerMath.Gesture.SCROLL) {
            controller.panBy(delta.x)
        }
    } while (event.changes.any { it.pressed })

    if (penning) {
        if (!pinched) cb.onPenEnd()
        return null
    }
    if (pinched || outcome != ViewerMath.Gesture.PENDING || start == null) return null
    if (cb.tapIsImmediate(start)) {
        cb.onTap(start)
        return null
    }
    val second = withTimeoutOrNull(doubleTapMs) { awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial) }
    if (second != null && hypot(second.position.x - last.x, second.position.y - last.y) <= slop * 8) {
        second.consume()
        waitForUpOrCancellation(PointerEventPass.Initial)?.consume()
        controller.doubleTap(second.position.x, second.position.y)
    } else {
        cb.onTap(start)
        return second
    }
    return null
}

private fun androidx.compose.ui.geometry.Offset.isSpecified() = x.isFinite() && y.isFinite()

/** The viewer gesture handler as a modifier. */
@Composable
fun Modifier.viewerGestures(controller: ViewerController, callbacks: ViewerCallbacks): Modifier {
    val current by rememberUpdatedState(callbacks)
    val config = LocalViewConfiguration.current
    return pointerInput(controller) {
        viewerGestures(controller, { current }, config.touchSlop, config.doubleTapTimeoutMillis)
    }
}

/**
 * "Page 2/3" with previous and next buttons and a slider for fast travel through a long document. A separate
 * composable so the editor layout can place it anywhere.
 */
@Composable
fun PageNavigator(controller: ViewerController, pageCount: Int, modifier: Modifier = Modifier, showSlider: Boolean = true) {
    if (pageCount <= 0) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val previous = stringResource(R.string.pdf_page_previous)
        val next = stringResource(R.string.pdf_page_next)
        TextButton(
            onClick = { controller.scrollToPage(controller.currentPage - 1) },
            enabled = controller.currentPage > 0,
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = previous },
        ) { Text("‹") }
        Text(
            stringResource(R.string.pdf_page_indicator, controller.currentPage + 1, pageCount),
            style = MaterialTheme.typography.labelLarge,
        )
        TextButton(
            onClick = { controller.scrollToPage(controller.currentPage + 1) },
            enabled = controller.currentPage < pageCount - 1,
            modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = next },
        ) { Text("›") }
        if (pageCount > 1 && showSlider) {
            val slider = stringResource(R.string.pdf_page_slider)
            Slider(
                value = controller.scrollFraction,
                onValueChange = controller::scrollToFraction,
                modifier = Modifier.weight(1f).widthIn(min = 80.dp).semantics { contentDescription = slider },
            )
        }
    }
}

/** The four directions of the nudge buttons. */
enum class Nudge(val dx: Float, val dy: Float) { LEFT(-1f, 0f), UP(0f, -1f), DOWN(0f, 1f), RIGHT(1f, 0f) }

/**
 * Small arrow buttons that move the selected item 1 pt per press, repeating while held, for exact placement on a
 * dotted line. [onBegin] is called once per press-and-hold (one undo step), [onStep] for every step.
 */
@Composable
fun NudgeControls(onBegin: () -> Unit, onStep: (dx: Float, dy: Float) -> Unit, modifier: Modifier = Modifier, showLabel: Boolean = true) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showLabel) Text(stringResource(R.string.pdf_nudge_label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 4.dp))
        Nudge.entries.forEach { direction ->
            val description = stringResource(
                when (direction) {
                    Nudge.LEFT -> R.string.pdf_nudge_left
                    Nudge.UP -> R.string.pdf_nudge_up
                    Nudge.DOWN -> R.string.pdf_nudge_down
                    Nudge.RIGHT -> R.string.pdf_nudge_right
                },
            )
            RepeatButton(description, onBegin, { onStep(direction.dx, direction.dy) }) {
                Text(
                    when (direction) {
                        Nudge.LEFT -> "←"
                        Nudge.UP -> "↑"
                        Nudge.DOWN -> "↓"
                        Nudge.RIGHT -> "→"
                    },
                )
            }
        }
    }
}

/** A button that acts once on press, and again every [REPEAT_MS] after a short hold. */
@Composable
private fun RepeatButton(description: String, onBegin: () -> Unit, onStep: () -> Unit, content: @Composable RowScope.() -> Unit) {
    val begin by rememberUpdatedState(onBegin)
    val step by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Row(
        Modifier
            .heightIn(min = 48.dp).widthIn(min = 48.dp)
            .semantics {
                contentDescription = description
                role = Role.Button
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown()
                    begin()
                    step()
                    val repeat = scope.launch {
                        delay(REPEAT_START_MS)
                        while (isActive) {
                            step()
                            delay(REPEAT_MS)
                        }
                    }
                    waitForUpOrCancellation()
                    repeat.cancel()
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

private const val REPEAT_START_MS = 400L
private const val REPEAT_MS = 70L
