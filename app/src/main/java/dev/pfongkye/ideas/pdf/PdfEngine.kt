package dev.pfongkye.ideas.pdf

import android.graphics.Bitmap
import dev.pfongkye.ideas.pdf.voice.TextLayerSource
import java.io.File

/** A rectangle in page points, origin at the top left of the page as displayed (after /Rotate and crop box). */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** Size of a page in points as displayed. */
data class PageSize(val width: Float, val height: Float)

enum class FieldKind { TEXT, CHECKBOX, RADIO, CHOICE, UNSUPPORTED }

data class FieldOption(val label: String, val selected: Boolean)

/** A form field of one page, in terms the UI needs and independent of the platform classes. */
data class FormField(
    /** Index of the widget on its page, used to address it in edits. */
    val index: Int,
    val page: Int,
    val kind: FieldKind,
    val rect: PageRect,
    val label: String,
    val text: String = "",
    val checked: Boolean = false,
    val options: List<FieldOption> = emptyList(),
    val multiline: Boolean = false,
    val maxLength: Int = 0,
    val readOnly: Boolean = false,
    val multiSelect: Boolean = false,
) {
    /** The user can change this field. */
    val editable: Boolean get() = !readOnly && kind != FieldKind.UNSUPPORTED
}

/** A change of one form field. */
sealed interface FormChange {
    data class SetText(val text: String) : FormChange

    /** A tap on a checkbox or a radio button. */
    data object Toggle : FormChange

    /** The selected entries of a combo box or list box. */
    data class SetChoice(val indices: List<Int>) : FormChange
}

/** Opens a PDF for display and form editing. The text layer (for voice filling) has no text on engines that cannot read it. Implementations are not thread-safe for the caller: use [PdfEngine] from one coroutine at a time per call. */
interface PdfEngine : AutoCloseable, TextLayerSource {
    val pageCount: Int
    val formType: PdfFormType

    /** Page sizes in points, as displayed. */
    fun pageSize(page: Int): PageSize

    /** Renders [page] at [widthPx] wide with its height in proportion. The caller owns the bitmap. */
    suspend fun render(page: Int, widthPx: Int): Bitmap

    /** The form fields of [page]. Empty when forms are not supported on this device. */
    suspend fun fields(page: Int): List<FormField>

    /** Applies [change] to the field and returns false when the engine refused it. */
    suspend fun apply(page: Int, field: FormField, change: FormChange): Boolean

    /** Writes the document with the applied form edits to [dest]. Does not touch the original file. */
    suspend fun writeForm(dest: File)
}

/**
 * What this device can do with PDFs. Form editing in `PdfRenderer` came with API 35 and is also in SDK extension 13
 * of Android 14. Page annotations came with API 36.1 and extension 18 and are not used yet (see docs/decisions.md),
 * but the level is kept here so the rule lives in one place and is testable with injected values.
 */
class PdfApiGate(private val sdkInt: Int, private val extensionOf14: () -> Int) {
    /** Whether `PdfRenderer` can read and edit AcroForm fields. */
    val formEditing: Boolean get() = sdkInt >= 35 || (sdkInt >= 34 && extensionOf14() >= FORMS_EXTENSION)

    /** Whether the page annotation APIs exist. */
    val annotations: Boolean get() = sdkInt >= 34 && extensionOf14() >= ANNOTATIONS_EXTENSION

    /** What the form screen offers for a document of [formType]. */
    fun support(formType: PdfFormType): FormSupport = when {
        formType == PdfFormType.NONE -> FormSupport.NO_FORM
        formType == PdfFormType.XFA -> FormSupport.XFA
        !formEditing -> FormSupport.DEVICE_TOO_OLD
        else -> FormSupport.FIELDS
    }

    enum class FormSupport {
        /** The PDF has no form fields: flat tools only. */
        NO_FORM,

        /** AcroForm and the device can edit it. */
        FIELDS,

        /** XFA forms are not supported: flat tools only, with a message. */
        XFA,

        /** AcroForm but this Android build cannot edit it: flat tools only, with a message. */
        DEVICE_TOO_OLD,
    }

    companion object {
        const val FORMS_EXTENSION = 13
        const val ANNOTATIONS_EXTENSION = 18

        fun forDevice(): PdfApiGate = PdfApiGate(
            android.os.Build.VERSION.SDK_INT,
            { android.os.ext.SdkExtensions.getExtensionVersion(android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) },
        )
    }
}
