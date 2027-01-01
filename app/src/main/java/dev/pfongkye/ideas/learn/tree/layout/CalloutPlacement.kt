package dev.pfongkye.ideas.learn.tree.layout

/** Top-left corner of a callout and whether it sits above its anchor. */
data class CalloutPos(val x: Float, val y: Float, val above: Boolean)

/**
 * Places a callout of [w] x [h] px next to a round anchor at ([ax], [ay]) with radius [aRadius], inside a view of [viewW] x [viewH].
 * It prefers the space above the anchor, flips below when there is more room there, and is clamped to keep [margin] px from every edge.
 * A callout bigger than the view is pinned to the top-left margin.
 */
fun placeCallout(
    ax: Float, ay: Float, aRadius: Float,
    w: Float, h: Float,
    viewW: Float, viewH: Float,
    margin: Float, gap: Float,
): CalloutPos {
    val spaceAbove = ay - aRadius - gap - margin
    val spaceBelow = viewH - margin - (ay + aRadius + gap)
    val above = spaceAbove >= h || spaceAbove >= spaceBelow
    val rawY = if (above) ay - aRadius - gap - h else ay + aRadius + gap
    return CalloutPos(
        x = clampStart(ax - w / 2f, w, viewW, margin),
        y = clampStart(rawY, h, viewH, margin),
        above = above,
    )
}

private fun clampStart(start: Float, size: Float, view: Float, margin: Float): Float {
    val max = view - margin - size
    return if (max < margin) margin else start.coerceIn(margin, max)
}
