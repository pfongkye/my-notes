package dev.pfongkye.ideas.capture

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class RecorderUiState(
    /** The service is alive and listening for the headset button. */
    val armed: Boolean = false,
    val recording: Boolean = false,
    /** Value of SystemClock.elapsedRealtime() when the current recording started. */
    val startedAtElapsedMs: Long = 0L,
    /** Last media key received from a headset, shown so button routing can be debugged. */
    val lastMediaKey: String? = null,
    val error: String? = null,
)

/**
 * State shared by the service, the tile, the widget and the UI.
 * They all run in one process, so a process-wide holder is enough.
 */
object RecorderState {
    private val _state = MutableStateFlow(RecorderUiState())
    val state: StateFlow<RecorderUiState> = _state.asStateFlow()

    fun update(transform: RecorderUiState.() -> RecorderUiState) = _state.update { it.transform() }
}
