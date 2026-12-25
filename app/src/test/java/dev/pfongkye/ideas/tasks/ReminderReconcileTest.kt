package dev.pfongkye.ideas.tasks

import android.content.Intent
import dev.pfongkye.ideas.data.CardTaskEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderReconcileTest {
    @Test
    fun reconcileSafely_runsReconcileAll() = runBlocking {
        val fake = FakeReminderScheduler()
        fake.reconcileSafely()
        assertEquals(1, fake.reconciled)
    }

    @Test
    fun reconcileSafely_reportsAFailureInsteadOfThrowing() = runBlocking {
        val failing = object : ReminderScheduler {
            override fun schedule(task: CardTaskEntity, atMs: Long) = Unit
            override fun cancel(taskId: String, dismissNotification: Boolean) = Unit
            override suspend fun reconcileAll() = throw IllegalStateException("boom")
        }
        val errors = mutableListOf<String>()
        failing.reconcileSafely { errors += it }
        assertEquals(listOf("IllegalStateException"), errors)
    }

    @Test
    fun isClockChange_acceptsTimeZoneAndTimeSetOnly() {
        assertTrue(isClockChange(Intent.ACTION_TIMEZONE_CHANGED))
        assertTrue(isClockChange(Intent.ACTION_TIME_CHANGED))
        assertFalse(isClockChange(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(isClockChange(null))
    }
}
