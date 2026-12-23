package dev.pfongkye.ideas.embedding

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingReadiness
import kotlinx.coroutines.CancellationException

sealed interface JobResult {
    data class Done(val embedded: Int) : JobResult

    /** The user paused. Nothing more runs until they resume. */
    data object Paused : JobResult

    /** Nothing was started: [readiness] is not READY (no consent yet, privacy on, no key, no model) or no model id exists. */
    data class NotReady(val readiness: EmbeddingReadiness) : JobResult

    /** A failure that can pass (network, rate limit, low memory): run again later with backoff. */
    data class Retry(val reason: String) : JobResult

    /** A failure that retrying does not fix, or the retries are used up. [reason] is a stable key or a class name, never text of a card. */
    data class Failed(val reason: String) : JobResult
}

/**
 * One run of the embedding job, without WorkManager so it can be tested: checks that the user confirmed the step (the
 * backfill never starts before [EmbeddingReadiness.READY]), that the user did not pause, and that an on-device model
 * fits in memory, then runs [EmbeddingRunner] and sorts failures into retry or fail.
 */
class EmbeddingJob(
    private val runner: EmbeddingRunner,
    private val readiness: () -> EmbeddingReadiness,
    /** Identifies the model now set for the step, or null when none can be named (no model installed). */
    private val modelId: () -> String?,
    private val client: () -> EmbeddingClient,
    private val isPaused: () -> Boolean,
    /** False while an on-device model must not be loaded now (low memory). Always true for the cloud. */
    private val memoryOk: () -> Boolean = { true },
    private val maxAttempts: Int = MAX_ATTEMPTS,
) {
    /** @param attempt number of earlier tries of this work, 0 for the first. */
    suspend fun execute(attempt: Int, onProgress: suspend (done: Int, total: Int) -> Unit = { _, _ -> }): JobResult {
        if (isPaused()) return JobResult.Paused
        val state = readiness()
        if (state != EmbeddingReadiness.READY) return JobResult.NotReady(state)
        val model = modelId() ?: return JobResult.NotReady(EmbeddingReadiness.MODEL_MISSING)
        if (!memoryOk()) return retryOrFail(attempt, "low_memory")
        return try {
            when (val outcome = runner.run(model, client(), isPaused, onProgress)) {
                is RunOutcome.Done -> JobResult.Done(outcome.embedded)
                is RunOutcome.Paused -> JobResult.Paused
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiException) {
            if (e.retryable) retryOrFail(attempt, e.errorKey ?: e.javaClass.simpleName) else JobResult.Failed(e.errorKey ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            // A database or I/O problem: worth another try, and the reason names only the class (no card text).
            retryOrFail(attempt, e.javaClass.simpleName)
        }
    }

    private fun retryOrFail(attempt: Int, reason: String): JobResult =
        if (attempt + 1 >= maxAttempts) JobResult.Failed(reason) else JobResult.Retry(reason)

    companion object {
        const val MAX_ATTEMPTS = 5
    }
}
