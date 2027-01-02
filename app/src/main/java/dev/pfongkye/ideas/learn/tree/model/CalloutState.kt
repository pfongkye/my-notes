package dev.pfongkye.ideas.learn.tree.model

/** What a tap on a node means under the selection rule of [CalloutState.tap]. */
enum class TapAction { SELECT, ACTIVATE, CLEAR }

/**
 * Which node shows the full-detail callout on the wheel and the map.
 *
 * Selection rule: a tap on a node whose label is fully shown keeps the single-tap behaviour (activate: open a leaf, re-centre a sector
 * with children, fly to an orb). A tap on a node whose label is cut off or hidden only selects it and shows the callout.
 * A second tap on the selected node activates it. A tap on empty space clears the selection.
 * Hover (mouse or stylus) and keyboard focus show the callout without changing the selection. Hover wins over selection, selection over focus.
 */
data class CalloutState(
    val selectedId: String? = null,
    val hoveredId: String? = null,
    val focusedId: String? = null,
) {
    val shownId: String? get() = hoveredId ?: selectedId ?: focusedId

    /** Applies a tap on [id] (null for empty space). [labelFull] tells whether that node's label is fully visible. */
    fun tap(id: String?, labelFull: Boolean): Pair<CalloutState, TapAction> = when {
        id == null -> copy(selectedId = null) to TapAction.CLEAR
        id == selectedId -> copy(selectedId = null) to TapAction.ACTIVATE
        labelFull -> copy(selectedId = null) to TapAction.ACTIVATE
        else -> copy(selectedId = id) to TapAction.SELECT
    }

    fun hover(id: String?) = copy(hoveredId = id)
    fun focus(id: String?) = copy(focusedId = id)

    /** Focus left [id]: clears focus only when it is still on [id], so a late event does not erase a newer focus. */
    fun blur(id: String) = if (focusedId == id) copy(focusedId = null) else this
}
