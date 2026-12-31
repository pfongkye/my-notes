package dev.pfongkye.ideas.capture

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.expenses.imports.ImportDedup
import dev.pfongkye.ideas.expenses.imports.ImportSummary
import dev.pfongkye.ideas.expenses.imports.ReceiptSource
import dev.pfongkye.ideas.modules.AppModule
import kotlinx.coroutines.launch
import java.io.InputStream

/**
 * The "Import as receipt" share target: PDFs and images sent from a shop app become pending receipts of the Expenses
 * module and are read in the background. It has no screen: it shows a toast with the result and closes. It is separate
 * from [ShareReceiverActivity] (Notes capture) so that one never gets in the way of the other.
 */
class ReceiptShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as IdeasApp).container
        if (AppModule.EXPENSES.id !in container.settings.enabledModuleIds) {
            toast(getString(R.string.receipt_import_module_off))
            finish()
            return
        }
        val uris = streamUris(intent)
        if (uris.isEmpty()) {
            toast(getString(R.string.receipt_import_nothing))
            finish()
            return
        }
        val sources = uris.map { UriReceiptSource(applicationContext, it) }
        lifecycleScope.launch {
            val summary = container.receiptImporter.import(sources, ImportDedup.LIVE_ONLY)
            toast(summaryText(this@ReceiptShareActivity, summary))
            finish()
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun streamUris(intent: Intent): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
            Intent.ACTION_SEND_MULTIPLE ->
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { uris += it }
        }
        if (uris.isEmpty()) {
            val clip: ClipData? = intent.clipData
            if (clip != null) for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        }
        return uris.toList()
    }

    companion object {
        /** "2 receipts imported, reading in background. 1 already imported." One sentence per kind of result that happened. */
        fun summaryText(context: Context, summary: ImportSummary): String {
            val res = context.resources
            val parts = buildList {
                if (summary.imported > 0) add(res.getQuantityString(R.plurals.receipt_import_imported, summary.imported, summary.imported))
                if (summary.duplicates > 0) add(res.getQuantityString(R.plurals.receipt_import_duplicates, summary.duplicates, summary.duplicates))
                if (summary.unsupported > 0) add(res.getString(R.string.receipt_import_unsupported))
                if (summary.failed > 0) add(res.getQuantityString(R.plurals.receipt_import_failed, summary.failed, summary.failed))
            }
            return parts.joinToString(". ").ifEmpty { res.getString(R.string.receipt_import_nothing) }
        }
    }
}

/** A shared uri, read through the content resolver. The name and type come from the provider. */
class UriReceiptSource(private val context: Context, private val uri: Uri) : ReceiptSource {
    override val name: String? = MediaFiles.displayName(context, uri)
    override val mime: String? = MediaFiles.resolveMime(context, uri)

    override fun open(): InputStream? = context.contentResolver.openInputStream(uri)
}
