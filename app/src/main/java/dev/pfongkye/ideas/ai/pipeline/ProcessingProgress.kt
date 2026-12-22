package dev.pfongkye.ideas.ai.pipeline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** What a long job is doing now. Counts are 1-based, and a total of 0 means unknown. */
sealed interface ProgressStep {
    data class Transcribing(val clip: Int = 0, val total: Int = 0) : ProgressStep

    data class ReadingPage(val page: Int = 0, val total: Int = 0) : ProgressStep

    data object Diagram : ProgressStep

    data class Condensing(val chunk: Int, val total: Int) : ProgressStep

    data object CreatingCard : ProgressStep
}

/** Where a step runs. Only shown to the user, it changes nothing about how the step runs. */
enum class Where { DEVICE, CLOUD }

data class Progress(val step: ProgressStep, val where: Where)

/**
 * The current step of every capture being processed, keyed by capture id. It lives in the app container,
 * so a screen rotation or a new screen sees the same state. Nothing is stored: a killed process has no
 * progress, and the job starts again from its saved steps.
 */
class ProcessingProgress {
    private val state = MutableStateFlow<Map<String, Progress>>(emptyMap())
    val steps: StateFlow<Map<String, Progress>> = state.asStateFlow()

    fun set(captureId: String, progress: Progress) = state.update { it + (captureId to progress) }

    fun clear(captureId: String) = state.update { it - captureId }
}

/**
 * Carried in the coroutine context of a pipeline run, so steps deep in the on-device code can report
 * without every interface taking a callback.
 */
class ProgressReporter(
    private val captureId: String,
    private val progress: ProcessingProgress,
) : AbstractCoroutineContextElement(Key) {
    fun report(step: ProgressStep, where: Where) = progress.set(captureId, Progress(step, where))

    companion object Key : CoroutineContext.Key<ProgressReporter>
}

/** Reports a step of the current pipeline run. Does nothing outside a run. */
suspend fun reportProgress(step: ProgressStep, where: Where = Where.DEVICE) {
    coroutineContext[ProgressReporter]?.report(step, where)
}
