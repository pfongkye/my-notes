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

    /** The run that wrote the entry of each capture, so a finished run clears only its own entry. */
    private val owners = HashMap<String, Any>()

    /** [run] identifies the pipeline run. A newer run replaces the entry and becomes its owner. */
    @Synchronized
    fun set(captureId: String, progress: Progress, run: Any = NO_RUN) {
        owners[captureId] = run
        state.update { it + (captureId to progress) }
    }

    /**
     * Removes the entry of [captureId]. With a [run], the entry goes only when that run wrote it last, so a
     * cancelled run that unwinds after a Retry started cannot erase the step text of the new run.
     */
    @Synchronized
    fun clear(captureId: String, run: Any = NO_RUN) {
        if (run !== NO_RUN && owners[captureId] !== run) return
        owners.remove(captureId)
        state.update { it - captureId }
    }

    private companion object {
        val NO_RUN = Any()
    }
}

/**
 * Carried in the coroutine context of a pipeline run, so steps deep in the on-device code can report
 * without every interface taking a callback.
 */
class ProgressReporter(
    private val captureId: String,
    private val progress: ProcessingProgress,
    /** Identifies this pipeline run. See [ProcessingProgress.clear]. */
    val run: Any = Any(),
) : AbstractCoroutineContextElement(Key) {
    fun report(step: ProgressStep, where: Where) = progress.set(captureId, Progress(step, where), run)

    companion object Key : CoroutineContext.Key<ProgressReporter>
}

/** Reports a step of the current pipeline run. Does nothing outside a run. */
suspend fun reportProgress(step: ProgressStep, where: Where = Where.DEVICE) {
    coroutineContext[ProgressReporter]?.report(step, where)
}
