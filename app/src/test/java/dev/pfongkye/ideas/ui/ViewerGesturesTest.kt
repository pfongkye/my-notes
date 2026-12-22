package dev.pfongkye.ideas.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.pdf.PageSize
import dev.pfongkye.ideas.pdf.ViewerMath.ViewPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Drives [viewerGestures] with real touch input over a list of four pages, with the same structure as the editor:
 * the handler on the container, a lazy list inside. Pages are 600 x 800 points shown 1200 px wide, so one point is
 * two pixels. Touches with x above 400 points count as "on the selected item".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w400dp-h600dp-xxhdpi")
class ViewerGesturesTest {
    @get:Rule
    val compose = createComposeRule()

    private class Log {
        val moves = mutableListOf<Pair<Float, Float>>()
        val taps = mutableListOf<PageTouch>()
        var penDown = 0
        var penMoves = 0
        var penEnd = 0
        var penCancel = 0
    }

    private val log = Log()
    private lateinit var controller: ViewerController
    private var armedPen = false
    private var immediateTaps = false
    private var attached by mutableStateOf(true)

    private fun callbacks() = ViewerCallbacks(
        onSelectedItem = { it.x > 400f },
        onTap = { log.taps += it },
        tapIsImmediate = { immediateTaps },
        onBeginMove = {},
        onMove = { dx, dy -> log.moves += dx to dy },
        penArmed = { armedPen },
        onPenDown = { log.penDown++ },
        onPenMove = { log.penMoves++ },
        onPenEnd = { log.penEnd++ },
        onPenCancel = { log.penCancel++ },
    )

    private fun setContent() {
        compose.setContent {
            val lazy = rememberLazyListState()
            controller = androidx.compose.runtime.remember { ViewerController(lazy, ViewPosition()) }
            controller.sizes = List(4) { PageSize(600f, 800f) }
            val callbacks = callbacks()
            if (attached) {
                Box(
                    Modifier.testTag("viewer").width(400.dp).height(600.dp)
                        .onSizeChanged { controller.onViewport(it.width.toFloat(), it.height.toFloat()) }
                        .viewerGestures(controller, callbacks),
                ) {
                    LazyColumn(state = lazy) {
                        items(4) { Box(Modifier.fillMaxWidth().aspectRatio(600f / 800f)) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun scrolled(): Boolean = controller.lazy.firstVisibleItemIndex > 0 || controller.lazy.firstVisibleItemScrollOffset > 0

    private fun drag(from: Offset, by: Offset) {
        compose.onNodeWithTag("viewer").performTouchInput {
            down(from)
            moveBy(by)
            up()
        }
        compose.waitForIdle()
    }

    private val outside = Offset(200f, 900f)
    private val onItem = Offset(1000f, 900f)

    private fun outsideDragScrolls(immediate: Boolean) {
        immediateTaps = immediate
        setContent()
        drag(outside, Offset(0f, -500f))
        assertTrue("scrolled with immediate=$immediate", scrolled())
        assertTrue(log.moves.isEmpty())
        assertTrue(log.taps.isEmpty())
    }

    @Test
    fun aOneFingerDragOutsideTheSelectedItemScrollsWhenATapWaitsForADoubleTap() = outsideDragScrolls(false)

    @Test
    fun aOneFingerDragOutsideTheSelectedItemScrollsWhenATapActsAtOnce() = outsideDragScrolls(true)

    @Test
    fun aOneFingerDragStartingOnTheSelectedItemMovesItAndDoesNotScroll() {
        setContent()
        drag(onItem, Offset(0f, 300f))
        assertFalse(scrolled())
        assertTrue(log.moves.isNotEmpty())
        // 300 px at 2 px per point is 150 points, whatever the number of events.
        assertEquals(150f, log.moves.sumOf { it.second.toDouble() }.toFloat(), 1f)
    }

    @Test
    fun withThePenArmedOneFingerDrawsAndTheListDoesNotScroll() {
        armedPen = true
        setContent()
        drag(outside, Offset(0f, -500f))
        assertEquals(1, log.penDown)
        assertTrue(log.penMoves > 0)
        assertEquals(1, log.penEnd)
        assertEquals(0, log.penCancel)
        assertFalse(scrolled())
    }

    @Test
    fun withThePenArmedTwoFingersDropTheStrokeAndScroll() {
        armedPen = true
        setContent()
        compose.onNodeWithTag("viewer").performTouchInput {
            down(0, Offset(200f, 900f))
            down(1, Offset(400f, 900f))
            repeat(5) {
                updatePointerBy(0, Offset(0f, -100f))
                updatePointerBy(1, Offset(0f, -100f))
                move()
            }
            up(0)
            up(1)
        }
        compose.waitForIdle()
        assertEquals(1, log.penCancel)
        assertEquals(0, log.penEnd)
        assertTrue(scrolled())
    }

    @Test
    fun twoFingersMovingUpScrollTheListWithoutThePen() {
        setContent()
        compose.onNodeWithTag("viewer").performTouchInput {
            down(0, Offset(200f, 900f))
            down(1, Offset(400f, 900f))
            repeat(5) {
                updatePointerBy(0, Offset(0f, -100f))
                updatePointerBy(1, Offset(0f, -100f))
                move()
            }
            up(0)
            up(1)
        }
        compose.waitForIdle()
        assertTrue(scrolled())
        assertEquals(1f, controller.zoom, 0.001f)
    }

    @Test
    fun aTouchRightAfterATapElsewhereIsHandledAsItsOwnGesture() {
        setContent()
        compose.onNodeWithTag("viewer").performTouchInput {
            down(outside)
            up()
            advanceEventTime(60)
            down(onItem)
            moveBy(Offset(0f, 300f))
            up()
        }
        compose.waitForIdle()
        assertEquals("the first tap is reported once", 1, log.taps.size)
        assertTrue("the second touch moves the item", log.moves.isNotEmpty())
    }

    @Test
    fun aStrokeInProgressIsCancelledWhenTheViewerLeavesTheScreen() {
        armedPen = true
        setContent()
        compose.onNodeWithTag("viewer").performTouchInput {
            down(outside)
            moveBy(Offset(0f, -100f))
        }
        compose.waitForIdle()
        assertEquals(0, log.penCancel)
        attached = false
        compose.waitForIdle()
        assertEquals(1, log.penCancel)
    }
}
