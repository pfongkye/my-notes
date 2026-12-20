package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.ai.Transcript
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TestTranscriptionRunnerTest {
    private val file = File.createTempFile("capture", ".m4a")

    private fun runner(
        cloud: String? = "we build a solar bench",
        reply: String = "we build a solar bench",
        audio: TestAudio? = TestAudio(file, cloud),
        benchmark: Boolean = false,
        fail: Exception? = null,
        modelIds: MutableList<String?> = mutableListOf(),
        chunks: List<ChunkTranscript> = emptyList(),
        seen: MutableList<TestTranscriptionState> = mutableListOf(),
    ): TestTranscriptionRunner {
        var ticks = 0L
        lateinit var r: TestTranscriptionRunner
        r = TestTranscriptionRunner(
            loadAudio = { audio },
            transcribe = { _, _, modelId, progress ->
                modelIds += modelId
                progress(0, 2)
                seen += r.state.value
                progress(1, 2)
                seen += r.state.value
                fail?.let { throw it }
                progress(2, 2)
                MeasuredTranscript(Transcript(reply, ON_DEVICE_PROVIDER, modelId ?: "m"), 20.0, chunks)
            },
            benchmarkRunning = { benchmark },
            languageTag = { "fr" },
            // 5 s between the two readings.
            nanoTime = { ticks.also { ticks += 5_000_000_000L } },
        )
        return r
    }

    @Test
    fun reportsProgressPerClipThenTheResultWithFigures() = runTest {
        val seen = mutableListOf<TestTranscriptionState>()
        val r = runner(reply = "we build a solar bench", cloud = "we build the solar bench", seen = seen)
        r.run("c1")
        assertEquals(TestTranscriptionState.Running("c1", 0, 2), seen[0])
        assertEquals(TestTranscriptionState.Running("c1", 1, 2), seen[1])
        val result = (r.state.value as TestTranscriptionState.Done).result
        assertEquals(5.0, result.elapsedSeconds, 1e-9)
        assertEquals(20.0, result.audioSeconds, 1e-9)
        assertEquals(0.25, result.realTimeFactor!!, 1e-9)
        assertEquals(0.2, result.wer!!, 1e-9)
        assertEquals("we build the solar bench", result.cloudText)
    }

    @Test
    fun withoutACloudTranscriptThereIsNoWer() = runTest {
        val r = runner(cloud = null)
        r.run("c1")
        val result = (r.state.value as TestTranscriptionState.Done).result
        assertNull(result.cloudText)
        assertNull(result.wer)
    }

    @Test
    fun refusesWhileABenchmarkRuns() = runTest {
        val r = runner(benchmark = true)
        r.run("c1")
        assertEquals(TestTranscriptionState.Failed("c1", TestFailure.BUSY), r.state.value)
    }

    @Test
    fun missingRecordingFails() = runTest {
        val r = runner(audio = null)
        r.run("c1")
        assertEquals(TestTranscriptionState.Failed("c1", TestFailure.AUDIO), r.state.value)
    }

    @Test
    fun mapsErrorsToFailures() = runTest {
        for ((error, expected) in listOf(
            AiException.OnDeviceLowMemory("Gemma", 1, 2, dev.pfongkye.ideas.ai.LowMemoryReason.LOW_FREE_MEMORY) to TestFailure.LOW_MEMORY,
            AiException.OnDeviceBusy() to TestFailure.BUSY,
            AiException.ModelNotInstalled(dev.pfongkye.ideas.ai.Capability.SPEECH_TO_TEXT) to TestFailure.NO_MODEL,
            AiException.AudioDecode() to TestFailure.AUDIO,
            IllegalStateException("x") to TestFailure.OTHER,
        )) {
            val r = runner(fail = error)
            r.run("c1")
            assertEquals(TestTranscriptionState.Failed("c1", expected), r.state.value)
        }
    }

    @Test
    fun cancellationReturnsToIdleAndCloseClearsAResult() = runTest {
        val cancelled = runner(fail = kotlinx.coroutines.CancellationException("stop"))
        try {
            cancelled.run("c1")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertEquals(TestTranscriptionState.Idle, cancelled.state.value)
        val r = runner()
        r.run("c1")
        assertTrue(r.state.value is TestTranscriptionState.Done)
        r.clear()
        assertFalse(r.state.value is TestTranscriptionState.Done)
    }

    @Test
    fun passesTheChosenModelAndExposesTheChunks() = runTest {
        val modelIds = mutableListOf<String?>()
        val chunks = listOf(
            ChunkTranscript(0, 0, 27_500, "we build a solar bench", 0, 0),
            ChunkTranscript(1, 26_500, 40_000, "a solar bench in the park", 3, null),
        )
        val r = runner(modelIds = modelIds, chunks = chunks)
        r.run("c1", "gemma-4-e4b-it")
        assertEquals(listOf<String?>("gemma-4-e4b-it"), modelIds)
        val result = (r.state.value as TestTranscriptionState.Done).result
        assertEquals("gemma-4-e4b-it", result.modelId)
        assertEquals(chunks, result.chunks)
    }

    @Test
    fun withoutAModelIdTheDefaultIsUsed() = runTest {
        val modelIds = mutableListOf<String?>()
        runner(modelIds = modelIds).run("c1")
        assertEquals(listOf<String?>(null), modelIds)
    }
}
