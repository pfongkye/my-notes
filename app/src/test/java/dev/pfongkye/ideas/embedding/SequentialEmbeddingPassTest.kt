package dev.pfongkye.ideas.embedding

import dev.pfongkye.ideas.ai.EmbeddingClient
import dev.pfongkye.ideas.ai.EmbeddingResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SequentialEmbeddingPassTest {
    private val client = object : EmbeddingClient {
        override suspend fun embed(texts: List<String>) = EmbeddingResult(emptyList(), null)
    }

    /** A pass that reports [total] items in batches of one, and is paused after [pauseAfter] if set. */
    private class Fake(val total: Int, val pauseAfter: Int? = null, val log: MutableList<String>) : EmbeddingPass {
        override suspend fun run(modelId: String, client: EmbeddingClient, isPaused: () -> Boolean, onProgress: suspend (Int, Int) -> Unit): RunOutcome {
            log += "start$total"
            var done = 0
            onProgress(0, total)
            while (done < total) {
                if (pauseAfter != null && done == pauseAfter) return RunOutcome.Paused(done)
                done++
                onProgress(done, total)
            }
            return RunOutcome.Done(done)
        }
    }

    @Test
    fun progressIsCumulative_andEmbeddedCountsAdd() = runBlocking {
        val log = mutableListOf<String>()
        val seen = mutableListOf<Pair<Int, Int>>()
        val outcome = SequentialEmbeddingPass(listOf(Fake(2, log = log), Fake(3, log = log))).run("m", client, { false }) { d, t -> seen += d to t }
        assertEquals(RunOutcome.Done(5), outcome)
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2, 2 to 5, 3 to 5, 4 to 5, 5 to 5), seen)
    }

    @Test
    fun stopsAtTheFirstPausedPass() = runBlocking {
        val log = mutableListOf<String>()
        val outcome = SequentialEmbeddingPass(listOf(Fake(2, log = log), Fake(3, pauseAfter = 1, log = log), Fake(4, log = log))).run("m", client, { false }) { _, _ -> }
        assertEquals(RunOutcome.Paused(3), outcome)
        assertEquals(listOf("start2", "start3"), log)
    }

    @Test
    fun anEmptyFirstPass_doesNotShiftTheSecond() = runBlocking {
        val seen = mutableListOf<Pair<Int, Int>>()
        val outcome = SequentialEmbeddingPass(listOf(Fake(0, log = mutableListOf()), Fake(1, log = mutableListOf()))).run("m", client, { false }) { d, t -> seen += d to t }
        assertEquals(RunOutcome.Done(1), outcome)
        assertEquals(listOf(0 to 0, 0 to 1, 1 to 1), seen)
    }
}
