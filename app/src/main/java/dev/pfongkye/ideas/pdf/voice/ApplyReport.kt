package dev.pfongkye.ideas.pdf.voice

/** A value that could not be put on the page because the form gave no place for it. */
data class NotPlaced(val label: String, val value: String)

/**
 * What applying the review did. Held in memory for the result sheet only: it holds what the user said, so it is never
 * saved or logged.
 *
 * [applied] counts values now in the form. [ticksSkipped] lists the labels of tick boxes that were not found, which the
 * user must tick. [notPlaced] are values of a flat form whose position was not found. [refused] counts form fields that
 * the engine did not accept. [tight] counts values squeezed into a small space, to be looked at. [overlayItems] is how many
 * items went on the page in one undo step. [fieldEdits] counts the values written into form fields, which that undo
 * does not take back.
 */
data class ApplyReport(
    val applied: Int = 0,
    val ticksSkipped: List<String> = emptyList(),
    val notPlaced: List<NotPlaced> = emptyList(),
    val refused: Int = 0,
    val tight: Int = 0,
    val overlayItems: Int = 0,
    val fieldEdits: Int = 0,
)
