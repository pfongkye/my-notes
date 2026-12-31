package dev.pfongkye.ideas.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * The keys of the sections of a list that the user folded. Sections start open: a month is short, and what the user
 * folds is kept through a rotation. Keys are those of `ExpenseGroup`, which differ between the two groupings, so each
 * grouping keeps its own folds.
 */
@Stable
class CollapsedSections(initial: Collection<String> = emptyList()) {
    private var keys by mutableStateOf(initial.toSet())

    fun isCollapsed(key: String): Boolean = key in keys

    fun toggle(key: String) {
        keys = if (key in keys) keys - key else keys + key
    }

    internal fun snapshot(): List<String> = keys.sorted()

    companion object {
        val Saver: Saver<CollapsedSections, Any> = listSaver(save = { it.snapshot() }, restore = { CollapsedSections(it) })
    }
}

@Composable
fun rememberCollapsedSections(): CollapsedSections = rememberSaveable(saver = CollapsedSections.Saver) { CollapsedSections() }
