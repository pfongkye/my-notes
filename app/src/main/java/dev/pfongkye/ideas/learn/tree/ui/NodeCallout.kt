package dev.pfongkye.ideas.learn.tree.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.learn.tree.layout.placeCallout
import dev.pfongkye.ideas.learn.tree.model.SkillNode
import kotlin.math.roundToInt

const val CALLOUT_TAG = "learn_tree_callout"

/** Where the callout points: centre and radius in px, relative to the [CalloutHost]. */
class CalloutAnchor(val x: Float, val y: Float, val radius: Float)

/**
 * Lays [content] out next to the anchor, above or below it, clamped inside the host. The host draws no background and has no pointer
 * handling, so gestures reach the view underneath; only the callout's own button takes clicks. [anchor] is read while placing,
 * so a moving anchor relayouts without recomposing.
 */
@Composable
fun CalloutHost(anchor: (widthPx: Float, heightPx: Float) -> CalloutAnchor?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val margin = with(density) { 8.dp.toPx() }
    val gap = with(density) { 6.dp.toPx() }
    Layout(content, modifier) { measurables, constraints ->
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val a = anchor(w.toFloat(), h.toFloat())
        val m = measurables.firstOrNull()
        if (m == null || a == null) return@Layout layout(w, h) {}
        val p = m.measure(Constraints(maxWidth = (w - 2 * margin).roundToInt().coerceAtLeast(0), maxHeight = (h - 2 * margin).roundToInt().coerceAtLeast(0)))
        val pos = placeCallout(a.x, a.y, a.radius, p.width.toFloat(), p.height.toFloat(), w.toFloat(), h.toFloat(), margin, gap)
        layout(w, h) { p.place(pos.x.roundToInt(), pos.y.roundToInt()) }
    }
}

/**
 * Full detail of one skill: whole title, mastery percent, level, due cards, overdue and locked or unlocked.
 * [hint] tells what a second tap does. [onIsolate] shows the "Only this domain" action.
 */
@Composable
fun NodeCallout(node: SkillNode, hint: String?, onIsolate: (() -> Unit)?, modifier: Modifier = Modifier) {
    val res = LocalResources.current
    val parts = remember(node, res.configuration) {
        val base = nodeStateParts(res, node)
        if (node.locked) base else base + res.getString(R.string.learn_tree_callout_unlocked)
    }
    Surface(
        modifier.testTag(CALLOUT_TAG).widthIn(max = 260.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(node.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 4, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.learn_tree_callout_mastery, node.masteryPercent), style = MaterialTheme.typography.bodyMedium)
            Text(parts.joinToString(" \u00b7 "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (hint != null) Text(hint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            if (onIsolate != null) TextButton(onClick = onIsolate) { Text(stringResource(R.string.learn_tree_filter_only_domain)) }
        }
    }
}
