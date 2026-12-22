package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.KeyTestResult
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KeyTestTextTest {
    @Test
    fun everyResultHasAReadableLine() {
        val context = RuntimeEnvironment.getApplication()
        val results = listOf(
            KeyTestResult.Valid, KeyTestResult.NoKey, KeyTestResult.Blocked, KeyTestResult.Rejected(401),
            KeyTestResult.Offline, KeyTestResult.ProviderProblem(503), KeyTestResult.Failed,
        )
        val lines = results.map { it.text(context) }
        assertTrue(lines.all { it.isNotBlank() })
        assertTrue(lines.toSet().size == results.size)
        assertTrue(KeyTestResult.ProviderProblem(503).text(context).contains("503"))
    }
}
