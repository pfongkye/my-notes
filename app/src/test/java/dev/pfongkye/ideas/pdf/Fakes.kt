package dev.pfongkye.ideas.pdf

import android.graphics.Bitmap
import java.io.File

/** A [PdfEngine] without a PDF: records what is applied, and writes a minimal valid-looking file. */
class FakePdfEngine(
    override val pageCount: Int = 2,
    override val formType: PdfFormType = PdfFormType.ACRO_FORM,
    private val fieldsByPage: Map<Int, List<FormField>> = emptyMap(),
    private val accept: Boolean = true,
) : PdfEngine {
    val applied = mutableListOf<Triple<Int, Int, FormChange>>()
    var formWrites = 0
    var closed = false

    override fun pageSize(page: Int) = PageSize(595f, 842f)

    override suspend fun render(page: Int, widthPx: Int): Bitmap = Bitmap.createBitmap(10, 14, Bitmap.Config.ARGB_8888)

    override suspend fun fields(page: Int) = fieldsByPage[page].orEmpty()

    override suspend fun apply(page: Int, field: FormField, change: FormChange): Boolean {
        if (accept) applied += Triple(page, field.index, change)
        return accept
    }

    override suspend fun writeForm(dest: File) {
        formWrites++
        dest.writeText(MINIMAL_PDF + "form")
    }

    override fun close() {
        closed = true
    }

    companion object {
        const val MINIMAL_PDF = "%PDF-1.4\n1 0 obj\n<<>>\nendobj\ntrailer\n<<>>\nstartxref\n0\n%%EOF\n"

        fun field(index: Int, page: Int = 0, kind: FieldKind = FieldKind.TEXT, readOnly: Boolean = false) =
            FormField(index, page, kind, PageRect(10f, 10f, 110f, 30f), "Champ $index", readOnly = readOnly)
    }
}
