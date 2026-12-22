package dev.pfongkye.ideas.pdf

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Point
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.models.FormEditRecord
import android.graphics.pdf.models.FormWidgetInfo
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Maps the platform's widget types to [FieldKind]. Kept apart from the engine so it can be tested. */
internal object FormWidgetMapping {
    fun kind(widgetType: Int, editableText: Boolean): FieldKind = when (widgetType) {
        FormWidgetInfo.WIDGET_TYPE_TEXTFIELD -> if (editableText) FieldKind.TEXT else FieldKind.UNSUPPORTED
        FormWidgetInfo.WIDGET_TYPE_CHECKBOX -> FieldKind.CHECKBOX
        FormWidgetInfo.WIDGET_TYPE_RADIOBUTTON -> FieldKind.RADIO
        FormWidgetInfo.WIDGET_TYPE_COMBOBOX, FormWidgetInfo.WIDGET_TYPE_LISTBOX -> FieldKind.CHOICE
        else -> FieldKind.UNSUPPORTED
    }

    /** Checkboxes and radio buttons report their state as the text value "true" or "false". */
    fun isChecked(textValue: String?): Boolean = textValue.equals("true", ignoreCase = true)

    fun formType(platform: Int): PdfFormType = when (platform) {
        PdfRenderer.PDF_FORM_TYPE_ACRO_FORM -> PdfFormType.ACRO_FORM
        PdfRenderer.PDF_FORM_TYPE_XFA_FOREGROUND, PdfRenderer.PDF_FORM_TYPE_XFA_FULL -> PdfFormType.XFA
        else -> PdfFormType.NONE
    }
}

/**
 * [PdfEngine] on the platform `PdfRenderer`. The renderer is not thread-safe and allows one open page at a time,
 * so every call runs on one dedicated thread and opens and closes its page inside the call.
 *
 * The form calls exist only on API 35 or SDK extension 13 of Android 14. They are used after [PdfApiGate.formEditing]
 * said so; before that [fields] returns nothing and [writeForm] fails.
 *
 * Not verified on a device: there was no emulator when this was written (see docs/tasks.md).
 */
class PlatformPdfEngine(file: File, private val gate: PdfApiGate = PdfApiGate.forDevice()) : PdfEngine {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (e: Exception) {
        descriptor.close()
        throw e
    }
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "pdf-engine") }
    private val dispatcher = executor.asCoroutineDispatcher()

    override val pageCount: Int = renderer.pageCount

    @SuppressLint("NewApi")
    override val formType: PdfFormType =
        if (gate.formEditing) FormWidgetMapping.formType(renderer.pdfFormType) else PdfFormType.NONE

    private val sizes: List<PageSize> = List(pageCount) { i ->
        renderer.openPage(i).use { PageSize(it.width.toFloat(), it.height.toFloat()) }
    }

    override fun pageSize(page: Int): PageSize = sizes[page]

    override suspend fun render(page: Int, widthPx: Int): Bitmap = withContext(dispatcher) {
        val size = sizes[page]
        val heightPx = (widthPx * size.height / size.width).roundToInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        // PdfRenderer draws no page background.
        bitmap.eraseColor(Color.WHITE)
        renderer.openPage(page).use {
            val matrix = Matrix().apply { setScale(widthPx / size.width, heightPx / size.height) }
            it.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        }
        bitmap
    }

    @SuppressLint("NewApi")
    override suspend fun fields(page: Int): List<FormField> = withContext(dispatcher) {
        if (!gate.formEditing) return@withContext emptyList()
        renderer.openPage(page).use { p ->
            p.formWidgetInfos.map { w ->
                val kind = FormWidgetMapping.kind(w.widgetType, w.isEditableText)
                FormField(
                    index = w.widgetIndex,
                    page = page,
                    kind = kind,
                    rect = w.widgetRect.let { PageRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) },
                    label = w.accessibilityLabel.orEmpty(),
                    text = if (kind == FieldKind.TEXT) w.textValue.orEmpty() else "",
                    checked = (kind == FieldKind.CHECKBOX || kind == FieldKind.RADIO) && FormWidgetMapping.isChecked(w.textValue),
                    options = w.listItems.map { FieldOption(it.label, it.isSelected) },
                    multiline = w.isMultiLineText,
                    maxLength = w.maxLength,
                    readOnly = w.isReadOnly,
                    multiSelect = w.isMultiSelect,
                )
            }
        }
    }

    @SuppressLint("NewApi")
    override suspend fun apply(page: Int, field: FormField, change: FormChange): Boolean = withContext(dispatcher) {
        if (!gate.formEditing) return@withContext false
        val builder = when (change) {
            is FormChange.SetText ->
                FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_TEXT, page, field.index).setText(change.text)
            FormChange.Toggle ->
                FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_CLICK, page, field.index)
                    .setClickPoint(Point(((field.rect.left + field.rect.right) / 2).roundToInt(), ((field.rect.top + field.rect.bottom) / 2).roundToInt()))
            is FormChange.SetChoice ->
                FormEditRecord.Builder(FormEditRecord.EDIT_TYPE_SET_INDICES, page, field.index).setSelectedIndices(change.indices.toIntArray())
        }
        renderer.openPage(page).use { it.applyEdit(builder.build()) }
        true
    }

    @SuppressLint("NewApi")
    override suspend fun writeForm(dest: File) = withContext(dispatcher) {
        check(gate.formEditing) { "forms not supported" }
        dest.parentFile?.mkdirs()
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        ParcelFileDescriptor.open(dest, mode).use { renderer.write(it, false) }
    }

    override fun close() {
        executor.execute {
            runCatching { renderer.close() }
            runCatching { descriptor.close() }
        }
        executor.shutdown()
    }

    companion object {
        /** Page count and form type of [file] for the import. */
        fun probe(file: File, gate: PdfApiGate = PdfApiGate.forDevice()): PdfProbe =
            PlatformPdfEngine(file, gate).use { PdfProbe(it.pageCount, it.formType) }
    }
}
