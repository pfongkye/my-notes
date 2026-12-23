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
import dev.pfongkye.ideas.pdf.voice.TextRun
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

    /** From the renderer when the device has the form APIs, else a best-effort look at the file (see [FormSniffer]). */
    @SuppressLint("NewApi")
    override val formType: PdfFormType =
        if (gate.formEditing) FormWidgetMapping.formType(renderer.pdfFormType) else FormSniffer.sniff(file)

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

    /**
     * The text of [page] from `Page.getTextContents()` (API 35 or extension 13, the same gate as forms). Any failure of the
     * platform gives no text, so the caller treats the page as a scan. The bounds are passed on as the platform gave them:
     * one box per character, one per run or none (see [TextRun]). Not verified on a device.
     */
    @SuppressLint("NewApi")
    override suspend fun runs(page: Int): List<TextRun> = withContext(dispatcher) {
        if (!gate.formEditing) return@withContext emptyList()
        try {
            renderer.openPage(page).use { p ->
                p.textContents.map { c ->
                    TextRun(c.text, c.bounds.map { PageRect(it.left, it.top, it.right, it.bottom) })
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** `Page.searchText` (same gate): the first box of each match. */
    @SuppressLint("NewApi")
    override suspend fun search(page: Int, query: String): List<PageRect> = withContext(dispatcher) {
        if (!gate.formEditing) return@withContext emptyList()
        try {
            renderer.openPage(page).use { p ->
                p.searchText(query).mapNotNull { m -> m.bounds.firstOrNull()?.let { PageRect(it.left, it.top, it.right, it.bottom) } }
            }
        } catch (e: Exception) {
            emptyList()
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

/** Looks for form markers in the raw file, for phones whose `PdfRenderer` cannot report the form type. */
object FormSniffer {
    fun sniff(file: File): PdfFormType {
        var acro = false
        var xfa = false
        file.inputStream().buffered().use { input ->
            val chunk = ByteArray(256 * 1024)
            var carry = ""
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                val text = carry + String(chunk, 0, n, Charsets.ISO_8859_1)
                if (text.contains("/XFA")) xfa = true
                if (text.contains("/AcroForm")) acro = true
                carry = text.takeLast(16)
            }
        }
        return if (xfa) PdfFormType.XFA else if (acro) PdfFormType.ACRO_FORM else PdfFormType.NONE
    }
}
