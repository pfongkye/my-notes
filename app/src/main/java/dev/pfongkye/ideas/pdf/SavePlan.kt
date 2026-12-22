package dev.pfongkye.ideas.pdf

import java.io.File

/** How "Save a copy" produces `filled.pdf`. */
enum class SavePlan {
    /** Nothing was changed: the copy is the original. */
    COPY_ORIGINAL,

    /** Only form fields changed: `PdfRenderer.write`, which keeps the PDF as it is, vector and selectable. */
    FORM_ONLY,

    /** Flat items on a PDF without form edits: every page is rendered and redrawn with the items (see [PdfFlattener]). */
    FLATTEN,

    /** Form edits and flat items: write the form first, then flatten that file. */
    FORM_THEN_FLATTEN;

    companion object {
        fun decide(formDirty: Boolean, hasOverlay: Boolean): SavePlan = when {
            formDirty && hasOverlay -> FORM_THEN_FLATTEN
            formDirty -> FORM_ONLY
            hasOverlay -> FLATTEN
            else -> COPY_ORIGINAL
        }
    }
}

/** A cheap check that a written PDF is complete, before it replaces the saved copy. */
object PdfStructureCheck {
    /** Problems found in [file]; empty when it has a header, an end marker and a startxref. */
    fun problems(file: File): List<String> {
        if (!file.isFile || file.length() < 16) return listOf("empty")
        val head = file.inputStream().use { it.readNBytes(1024) }
        val tail = file.inputStream().use { input ->
            val skip = (file.length() - 2048).coerceAtLeast(0)
            input.skip(skip)
            input.readNBytes(2048)
        }
        val tailText = String(tail, Charsets.ISO_8859_1)
        val found = mutableListOf<String>()
        if (!String(head, Charsets.ISO_8859_1).contains("%PDF-")) found += "no header"
        if (!tailText.contains("%%EOF")) found += "no end marker"
        if (!tailText.contains("startxref")) found += "no startxref"
        return found
    }
}
