package dev.pfongkye.ideas.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.data.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class PdfImportOutcome { OPENED, NOT_A_PDF, FAILED }

data class PdfImportResult(val outcome: PdfImportOutcome, val id: String? = null)

/** Copies a picked or shared PDF into the module's storage and renders its first page as a thumbnail. */
class PdfImporter(private val context: Context, private val store: PdfStore) {
    suspend fun import(uri: Uri): PdfImportResult = withContext(Dispatchers.IO) {
        try {
            val mime = MediaFiles.resolveMime(context, uri)
            if (MediaFiles.kindOf(mime) != MediaKind.PDF) return@withContext PdfImportResult(PdfImportOutcome.NOT_A_PDF)
            val name = MediaFiles.displayName(context, uri)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("no stream")
            val meta = input.use { store.import(it, name ?: "PDF", PlatformPdfEngine.Companion::probe) }
            writeThumbnail(store.original(meta.id), store.thumb(meta.id))
            PdfImportResult(PdfImportOutcome.OPENED, meta.id)
        } catch (e: Exception) {
            PdfImportResult(PdfImportOutcome.FAILED)
        }
    }

    private suspend fun writeThumbnail(pdf: File, png: File) {
        runCatching {
            PlatformPdfEngine(pdf).use { engine ->
                val bitmap = engine.render(0, THUMB_WIDTH_PX)
                png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 90, it) }
                bitmap.recycle()
            }
        }
    }

    private companion object {
        const val THUMB_WIDTH_PX = 240
    }
}
