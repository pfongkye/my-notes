package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.OverlayEditor
import dev.pfongkye.ideas.pdf.TextItem
import dev.pfongkye.ideas.pdf.newOverlayId

/** Where a dictated text goes. */
sealed interface DictationTarget {
    /** A new text item whose top left corner is at ([x], [y]) points of [page]. */
    data class NewAt(val page: Int, val x: Float, val y: Float) : DictationTarget

    /** The text of the item [id] is replaced. */
    data class Existing(val id: String) : DictationTarget

    /** The text field of the text dialog of the item [id]. The dialog puts the words in its field, nothing is placed yet. */
    data class Field(val id: String) : DictationTarget
}

/** Puts a dictated text on the page through the overlay, as one undo step. */
object DictationPlacement {
    /**
     * Returns the id of the item that now holds [text], or null when nothing was placed (a blank text, or an item that
     * is gone or is not a text). A new item has [size] points. Both cases are a single undo step, so one undo removes
     * the new item or restores the previous text. The item stays a normal [TextItem]: editable and draggable.
     */
    fun place(overlay: OverlayEditor, target: DictationTarget, text: String, size: Float, newId: () -> String = ::newOverlayId): String? {
        if (text.isBlank()) return null
        return when (target) {
            is DictationTarget.NewAt -> {
                val item = TextItem(newId(), target.page, target.x, target.y, size, text)
                overlay.add(item)
                item.id
            }
            is DictationTarget.Existing -> {
                val current = overlay.items.value.firstOrNull { it.id == target.id } as? TextItem ?: return null
                overlay.replace(current.copy(text = text))
                current.id
            }
            is DictationTarget.Field -> null
        }
    }
}
