package dev.pfongkye.ideas.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.pdf.PdfImportOutcome

/** MIME types offered by the picker. Providers report PDFs in several ways, so the import checks the file again. */
internal val PDF_PICKER_TYPES = arrayOf("application/pdf", "application/x-pdf", "application/octet-stream")

/** The PDF forms module: the home list, or the document [openId] being filled in. */
@Composable
fun PdfModule(
    home: PdfHomeViewModel,
    openId: String?,
    onOpenChange: (String?) -> Unit,
    /** Voice filling asks to install a model or to choose a provider: both screens are in the Notes module. */
    onOpenModels: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
) {
    val context = LocalContext.current
    val state by home.state.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            home.import(uri) { outcome, id ->
                when (outcome) {
                    PdfImportOutcome.OPENED -> onOpenChange(id)
                    PdfImportOutcome.NOT_A_PDF -> Toast.makeText(context, R.string.pdf_import_not_pdf, Toast.LENGTH_LONG).show()
                    PdfImportOutcome.FAILED -> Toast.makeText(context, R.string.pdf_import_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    // "Mes informations" is drawn over the open form, so nothing of the form is lost when the user goes there and back.
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    if (openId != null && state.documents.any { it.id == openId }) {
        BackHandler { onOpenChange(null); home.refresh() }
        PdfEditorScreen(
            documentId = openId,
            onClose = { onOpenChange(null); home.refresh() },
            onOpenModels = onOpenModels,
            onOpenProviders = onOpenProviders,
            onOpenProfile = { profileOpen = true },
        )
    } else {
        PdfHomeScreen(
            state = state,
            thumbnail = home::thumbnail,
            onPickPdf = { picker.launch(PDF_PICKER_TYPES) },
            onOpen = { onOpenChange(it) },
            onDelete = home::delete,
            onOpenProfile = { profileOpen = true },
        )
    }
    if (profileOpen) ProfileHost(onClose = { profileOpen = false })
}
