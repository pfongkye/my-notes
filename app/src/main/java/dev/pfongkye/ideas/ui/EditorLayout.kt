package dev.pfongkye.ideas.ui

import kotlin.math.max
import kotlin.math.min

/** How the PDF editor arranges its chrome around the page. */
enum class EditorLayoutClass {
    /** Slim top bar, the page, and a tool strip at the bottom. */
    PORTRAIT_COMPACT,

    /** Slim top bar, a vertical tool rail on the left, and the page using the full height next to it. */
    LANDSCAPE_RAIL,
}

/** Sizes of the editor chrome, in dp. The composables use the same numbers, so the estimate below matches the screen. */
object EditorChrome {
    const val TOP_BAR_DP = 48f

    /** Icon, vertical padding of a tool button and of the strip around it, without the label. */
    const val STRIP_BASE_DP = 44f

    /** One line of a tool label at font scale 1 (a 16 sp line height). */
    const val LABEL_LINE_DP = 16f
    const val RAIL_BASE_DP = 72f

    /** The page must keep at least this share of the height in portrait. */
    const val MIN_PAGE_SHARE = 0.7f
}

/** Height of the tool strip at the bottom, which grows with the font scale because of the labels. */
fun toolStripHeightDp(fontScale: Float): Float = EditorChrome.STRIP_BASE_DP + EditorChrome.LABEL_LINE_DP * max(1f, fontScale)

/** Width of the tool rail in landscape. Labels are one line, so the rail widens a little with the font. */
fun railWidthDp(fontScale: Float): Float = EditorChrome.RAIL_BASE_DP * (0.6f + 0.4f * max(1f, fontScale))

/** Height of one tool button in the rail: icon, one label line and 8 dp of padding. */
fun railButtonHeightDp(fontScale: Float): Float = 32f + EditorChrome.LABEL_LINE_DP * max(1f, fontScale)

/**
 * Columns of the rail: 1 when the [toolCount] buttons fit in the [availableHeightDp] under the top bar, else 2, so
 * that no tool is hidden behind a scroll on a short landscape window with a large font.
 */
fun railColumns(availableHeightDp: Float, fontScale: Float, toolCount: Int): Int =
    if (toolCount * (railButtonHeightDp(fontScale) + 2f) + 8f <= availableHeightDp) 1 else 2

/**
 * Share of the window height (0 to 1) left to the page. [systemBarsDp] is the height taken by the status and
 * navigation bars. With [immersive] the top bar and the tool strip are hidden. The floating item bar, the page
 * indicator and the snackbar are drawn over the page and take no height.
 */
fun pageHeightShare(
    layout: EditorLayoutClass, heightDp: Float, fontScale: Float, systemBarsDp: Float = 0f, immersive: Boolean = false,
): Float {
    if (heightDp <= 0f) return 0f
    val chrome = if (immersive) 0f else when (layout) {
        EditorLayoutClass.PORTRAIT_COMPACT -> EditorChrome.TOP_BAR_DP + toolStripHeightDp(fontScale)
        EditorLayoutClass.LANDSCAPE_RAIL -> EditorChrome.TOP_BAR_DP
    }
    return ((heightDp - systemBarsDp - chrome) / heightDp).coerceIn(0f, 1f)
}

/**
 * The layout for a window of [widthDp] by [heightDp] at [fontScale]. A window wider than tall gets the rail. A
 * portrait window also gets the rail when the strip and bar would leave the page less than
 * [EditorChrome.MIN_PAGE_SHARE] of the height (a short split-screen window with a large font).
 */
fun layoutClassFor(widthDp: Float, heightDp: Float, fontScale: Float, systemBarsDp: Float = 0f): EditorLayoutClass = when {
    widthDp > heightDp -> EditorLayoutClass.LANDSCAPE_RAIL
    pageHeightShare(EditorLayoutClass.PORTRAIT_COMPACT, heightDp, fontScale, systemBarsDp) < EditorChrome.MIN_PAGE_SHARE ->
        EditorLayoutClass.LANDSCAPE_RAIL
    else -> EditorLayoutClass.PORTRAIT_COMPACT
}

/** Where the floating bar goes: top left corner in the same unit as the inputs, and whether it is below the item. */
data class BarPlacement(val x: Float, val y: Float, val below: Boolean)

/**
 * Places a bar of [barW] by [barH] next to the item whose rectangle on screen is given by the four anchor values.
 * The bar sits above the item, centered on it. When there is no room above it goes below, and when there is no room
 * either side (the item fills the view) it overlaps the item, kept inside the view. It never leaves the
 * [viewW] by [viewH] area, keeping [margin] from the edges.
 */
fun floatingBarPlacement(
    anchorLeft: Float, anchorTop: Float, anchorRight: Float, anchorBottom: Float,
    barW: Float, barH: Float, viewW: Float, viewH: Float, gap: Float, margin: Float,
): BarPlacement {
    val minX = margin
    val maxX = max(minX, viewW - barW - margin)
    val x = ((anchorLeft + anchorRight) / 2f - barW / 2f).coerceIn(minX, maxX)
    val above = anchorTop - gap - barH
    val below = anchorBottom + gap
    val minY = margin
    val maxY = max(minY, viewH - barH - margin)
    return when {
        above >= minY -> BarPlacement(x, min(above, maxY), false)
        below <= maxY -> BarPlacement(x, below, true)
        else -> BarPlacement(x, above.coerceIn(minY, maxY), false)
    }
}
