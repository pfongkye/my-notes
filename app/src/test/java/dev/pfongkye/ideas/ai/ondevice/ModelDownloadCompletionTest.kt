package dev.pfongkye.ideas.ai.ondevice

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelDownloadCompletionTest {
    private val store = ModelStore(tempDir())
    private val model = testModel("gemma")

    private fun install() {
        store.modelDir(model).mkdirs()
        store.installedFile(model).writeBytes(ByteArray(4))
    }

    @Test
    fun requeuesWaitingCapturesOnceTheModelIsInstalled() = runTest {
        install()
        var calls = 0
        assertTrue(ModelDownloadCompletion.onFinished(model, store) { calls++ })
        assertEquals(1, calls)
    }

    @Test
    fun doesNotRequeueWhenTheFileIsNotThere() = runTest {
        var calls = 0
        assertFalse(ModelDownloadCompletion.onFinished(model, store) { calls++ })
        assertEquals(0, calls)
    }

    @Test
    fun aFailingRequeueDoesNotThrow() = runTest {
        install()
        assertFalse(ModelDownloadCompletion.onFinished(model, store) { error("database closed") })
    }

    @Test(expected = kotlinx.coroutines.CancellationException::class)
    fun cancellationPropagates() = runTest {
        install()
        ModelDownloadCompletion.onFinished(model, store) { throw kotlinx.coroutines.CancellationException("stop") }
    }
}
