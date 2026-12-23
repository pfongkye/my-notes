package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.pdf.PageRect

enum class TargetKind {
    /** A free text box: name, date, address... */
    TEXT,

    /** One or several boxes to tick, of which the spoken answer picks one (GARÇON / FILLE). */
    CHECK_GROUP,

    /** A combo box or list box of an AcroForm. */
    CHOICE,
}

enum class TargetSource {
    /** A real form field: the app can set it exactly. */
    ACROFORM,

    /** Found by reading the text layer of a flat page: the position comes from the text bounds. */
    TEXT_LAYER,

    /** Found with limited information: bounds estimated from a whole run, or a search for a common label. Position is a guess. */
    APPROXIMATE,
}

/**
 * One choice of a [FillTarget]. [box] is where the tick goes, in displayed page points (null when the position is
 * unknown). [fieldIndex] addresses the AcroForm widget when there is one.
 */
data class TargetOption(val label: String, val box: PageRect? = null, val fieldIndex: Int? = null)

/**
 * Something on a page the user can fill by speaking. Only [id], [kind], [label] and the option labels are ever sent to
 * a model: positions and the current value stay on the phone.
 *
 * [rect] is where to write, in displayed page points (after /Rotate and crop box). For a flat form it stops before
 * the next label of the same line, so a text item placed there does not cover it. [labelRect] is the label itself.
 * Both are null when the text layer gave no positions.
 */
data class FillTarget(
    val id: String,
    val page: Int,
    val kind: TargetKind,
    val label: String,
    val options: List<TargetOption> = emptyList(),
    val current: String = "",
    val rect: PageRect? = null,
    val labelRect: PageRect? = null,
    val source: TargetSource = TargetSource.TEXT_LAYER,
    /** The AcroForm widget index of a [TargetKind.TEXT] or [TargetKind.CHOICE] target. */
    val fieldIndex: Int? = null,
)

/** A line of the page that looks like a section title (`1 - ENFANT`, `RESPONSABLES`). [top] is in displayed page points. Only used to tell whose details a label asks for. */
data class SectionHeading(val page: Int, val top: Float, val text: String)

/** What reading a document for targets found. */
sealed interface ExtractionResult {
    /** [positioned] is false when no target has a rectangle, so a flat form can only be filled by a text item the user places. */
    data class Found(val targets: List<FillTarget>, val positioned: Boolean, val headings: List<SectionHeading> = emptyList()) : ExtractionResult

    /** No form fields and no text: a scan. The UI stays with dictating into text items and says why. */
    data object NoTextLayer : ExtractionResult

    /** There is text but no label that looks like a field. */
    data object NoTargets : ExtractionResult
}
