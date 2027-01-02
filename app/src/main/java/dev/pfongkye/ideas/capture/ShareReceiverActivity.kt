package dev.pfongkye.ideas.capture

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.MainActivity
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.data.importCandidates
import dev.pfongkye.ideas.data.planImport
import dev.pfongkye.ideas.learn.ingest.LearnShare
import dev.pfongkye.ideas.modules.AppModule
import dev.pfongkye.ideas.pdf.PdfImportOutcome
import dev.pfongkye.ideas.pdf.PdfImporter
import dev.pfongkye.ideas.ui.IdeasTheme
import dev.pfongkye.ideas.ui.ShareTargetDialog
import kotlinx.coroutines.launch

/**
 * Receives ACTION_SEND and ACTION_SEND_MULTIPLE (images, PDFs, text) and stores everything shared
 * in one capture, which is queued like any other. It has no screen: it shows a toast and closes. A single PDF
 * with the forms module on first asks whether it goes to Notes or to Forms.
 */
class ShareReceiverActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val candidates = importCandidates(this, streamUris(intent))
        val plan = planImport(candidates, intent.getStringExtra(Intent.EXTRA_TEXT))
        if (plan.isEmpty) {
            toast(R.string.import_nothing)
            finish()
            return
        }
        val container = (application as IdeasApp).container
        val enabledModules = container.settings.enabledModuleIds
        val choices = ShareChoices.offered(
            formsEnabled = AppModule.PDF_FORMS.id in enabledModules,
            learnEnabled = AppModule.LEARN.id in enabledModules,
            candidates = candidates,
            hasText = plan.text != null,
        )
        if (choices.size > 1) {
            setContent {
                IdeasTheme {
                    ShareTargetDialog(
                        onNotes = { importToNotes(plan) },
                        onForms = { importToForms(plan.items.first()) },
                        onDismiss = { finish() },
                        onLearn = if (ShareChoice.LEARN in choices) ({ importToLearn(plan) }) else null,
                        showForms = ShareChoice.FORMS in choices,
                    )
                }
            }
        } else {
            importToNotes(plan)
        }
    }

    /** Hands the share to the Learn tab, which opens "Add a source" on it. Nothing is read or sent here. */
    private fun importToLearn(plan: dev.pfongkye.ideas.data.ImportPlan<Uri>) {
        val container = (application as IdeasApp).container
        container.learnShare.value = LearnShare(plan.items, plan.text)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }

    private fun importToNotes(plan: dev.pfongkye.ideas.data.ImportPlan<Uri>) {
        val repository = (application as IdeasApp).container.captures
        lifecycleScope.launch {
            try {
                repository.importCapture(plan.items, plan.text)
                toast(if (plan.skipped > 0) R.string.import_saved_some_skipped else R.string.import_saved)
            } catch (e: Exception) {
                toast(R.string.import_failed)
            }
            finish()
        }
    }

    /** Stores the PDF in the forms module, then opens the app on it. */
    private fun importToForms(uri: Uri) {
        val container = (application as IdeasApp).container
        lifecycleScope.launch {
            val result = PdfImporter(applicationContext, container.pdfStore).import(uri)
            if (result.outcome == PdfImportOutcome.OPENED) {
                container.pdfToOpen.value = result.id
                startActivity(
                    Intent(this@ShareReceiverActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            } else {
                toast(if (result.outcome == PdfImportOutcome.NOT_A_PDF) R.string.pdf_import_not_pdf else R.string.pdf_import_failed)
            }
            finish()
        }
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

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
}
