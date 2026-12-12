package dev.pfongkye.ideas.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureWithMedia
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class CaptureItem(
    val id: String,
    val createdAt: Long,
    val status: CaptureStatus,
    val error: String?,
    val durationMs: Long?,
    val audioFile: File?,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as IdeasApp).container
    private val audioPlayer = AudioPlayer()

    val settings = container.settings
    val playingId: StateFlow<String?> = audioPlayer.playingId

    val captures: StateFlow<List<CaptureItem>> = container.captures.observeCaptures()
        .map { list -> list.map { it.toItem() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun togglePlayback(item: CaptureItem) {
        item.audioFile?.let { audioPlayer.toggle(item.id, it) }
    }

    fun delete(item: CaptureItem) {
        if (playingId.value == item.id) audioPlayer.stop()
        viewModelScope.launch { container.captures.delete(item.id) }
    }

    override fun onCleared() {
        audioPlayer.stop()
    }

    private fun CaptureWithMedia.toItem(): CaptureItem {
        val audio = media.firstOrNull()
        return CaptureItem(
            id = capture.id,
            createdAt = capture.createdAt,
            status = capture.status,
            error = capture.error,
            durationMs = audio?.durationMs,
            audioFile = audio?.let { container.captures.mediaFile(it) },
        )
    }
}
