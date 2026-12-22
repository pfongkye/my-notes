package dev.pfongkye.ideas.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.pdf.PdfDocumentMeta
import dev.pfongkye.ideas.pdf.PdfImportOutcome
import dev.pfongkye.ideas.pdf.PdfStore
import dev.pfongkye.ideas.pdf.PdfImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the PDF home screen shows. [totalBytes] is what the whole module stores. */
data class PdfHomeState(
    val documents: List<PdfDocumentMeta> = emptyList(),
    val totalBytes: Long = 0,
    val importing: Boolean = false,
)

/** Lists, imports and deletes the PDFs of the forms module. Shared by the module home and Settings > Modules. */
class PdfHomeViewModel(application: Application) : AndroidViewModel(application) {
    private val store: PdfStore = (application as IdeasApp).container.pdfStore
    private val importer = PdfImporter(application, store)
    private val _state = MutableStateFlow(PdfHomeState())
    val state: StateFlow<PdfHomeState> = _state

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val (docs, bytes) = withContext(Dispatchers.IO) { store.list() to store.sizeBytes() }
            _state.update { it.copy(documents = docs, totalBytes = bytes) }
        }
    }

    fun thumbnail(id: String): File = store.thumb(id)

    /** Copies the picked PDF into private storage, reads its page count and first page, then reports its id. */
    fun import(uri: Uri, onDone: (PdfImportOutcome, String?) -> Unit) {
        viewModelScope.launch {
            _state.update { it.copy(importing = true) }
            val result = importer.import(uri)
            _state.update { it.copy(importing = false) }
            refresh()
            onDone(result.outcome, result.id)
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.delete(id) }
            refresh()
        }
    }

    /** Deletes every PDF of the module and reports the bytes freed. */
    fun deleteAll(onDone: (Long) -> Unit) {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                dev.pfongkye.ideas.pdf.PdfSharing.clear(getApplication())
                store.deleteAll()
            }
            refresh()
            onDone(freed)
        }
    }
}
