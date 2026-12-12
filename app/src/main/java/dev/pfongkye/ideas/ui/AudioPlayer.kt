package dev.pfongkye.ideas.ui

import android.media.MediaPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Plays one recording at a time so captures can be checked from the list. */
class AudioPlayer {
    private var player: MediaPlayer? = null
    private val _playingId = MutableStateFlow<String?>(null)
    val playingId: StateFlow<String?> = _playingId.asStateFlow()

    fun toggle(id: String, file: File) {
        val wasPlaying = _playingId.value == id
        stop()
        if (wasPlaying) return
        val p = MediaPlayer()
        try {
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stop() }
            p.prepare()
            p.start()
            player = p
            _playingId.value = id
        } catch (e: Exception) {
            p.release()
        }
    }

    fun stop() {
        player?.release()
        player = null
        _playingId.value = null
    }
}
