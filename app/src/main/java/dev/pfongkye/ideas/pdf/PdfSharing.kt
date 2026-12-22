package dev.pfongkye.ideas.pdf

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Hands the saved copy to other apps. Only a copy in `cache/pdf-share` is exposed, never the module storage. */
object PdfSharing {
    private const val FOLDER = "pdf-share"

    fun authority(context: Context) = context.packageName + ".fileprovider"

    /** Copies [filled] to the shared cache under a readable [name] and returns it. Replaces the previous share. */
    fun prepare(context: Context, filled: File, name: String): File {
        val folder = File(context.cacheDir, FOLDER).apply { deleteRecursively(); mkdirs() }
        val safe = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().ifEmpty { "PDF" }
        return File(folder, "$safe.pdf").also { filled.copyTo(it, overwrite = true) }
    }

    /** The send intent for the prepared [file]. */
    fun sendIntent(context: Context, file: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, authority(context), file)
        return Intent(Intent.ACTION_SEND)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    fun clear(context: Context) {
        File(context.cacheDir, FOLDER).deleteRecursively()
    }
}
