package dev.pfongkye.ideas.tasks

import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

class ReminderPlannerTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val now = LocalDateTime.of(2025, 6, 10, 12, 0).atZone(paris).toInstant().toEpochMilli()

    private fun ms(date: LocalDate, hour: Int, minute: Int = 0, zone: ZoneId = paris) =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun task(dueAt: Long?, hasTime: Boolean, done: Boolean = false) =
        CardTaskEntity("t1", "c1", "Call", done, dueAt, hasTime, 0, 0)

    private fun plan(task: CardTaskEntity, status: CardStatus? = CardStatus.KEPT, zone: ZoneId = paris) =
        ReminderPlanner.plan(task, status, now, zone)

    @Test
    fun futureTimedDue_firesAtThatTime() {
        val at = ms(LocalDate.of(2025, 6, 12), 15, 30)
        assertEquals(ReminderPlan.Schedule(at), plan(task(at, true)))
    }

    @Test
    fun dateOnlyDue_firesAtNineLocal_whateverTimeIsStored() {
        val day = LocalDate.of(2025, 6, 12)
        val expected = ms(day, ReminderPlanner.DEFAULT_REMINDER_HOUR)
        assertEquals(9, ReminderPlanner.DEFAULT_REMINDER_HOUR)
        assertEquals(ReminderPlan.Schedule(expected), plan(task(ms(day, 9), false)))
        assertEquals(ReminderPlan.Schedule(expected), plan(task(ms(day, 0), false)))
    }

    @Test
    fun dateOnlyDue_onTheSpringForwardDay_isNineLocalSummerTime() {
        val day = LocalDate.of(2025, 3, 30)
        val early = LocalDateTime.of(2025, 3, 1, 0, 0).atZone(paris).toInstant().toEpochMilli()
        val plan = ReminderPlanner.plan(task(ms(day, 9), false), CardStatus.KEPT, early, paris)
        // 09:00 CEST (UTC+2) is 07:00 UTC.
        assertEquals(ReminderPlan.Schedule(java.time.Instant.parse("2025-03-30T07:00:00Z").toEpochMilli()), plan)
    }

    @Test
    fun dateOnlyDue_onTheFallBackDay_isNineLocalWinterTime() {
        val day = LocalDate.of(2025, 10, 26)
        val early = LocalDateTime.of(2025, 10, 1, 0, 0).atZone(paris).toInstant().toEpochMilli()
        val plan = ReminderPlanner.plan(task(ms(day, 9), false), CardStatus.KEPT, early, paris)
        assertEquals(ReminderPlan.Schedule(java.time.Instant.parse("2025-10-26T08:00:00Z").toEpochMilli()), plan)
    }

    @Test
    fun dateOnlyDue_followsTheZoneOfTheDevice() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val stored = ms(LocalDate.of(2025, 6, 12), 9, zone = tokyo)
        assertEquals(ReminderPlan.Schedule(stored), plan(task(stored, false), zone = tokyo))
    }

    @Test
    fun pastDue_isNotScheduled() {
        assertEquals(ReminderPlan.Cancel, plan(task(now - 1, true)))
        assertEquals(ReminderPlan.Cancel, plan(task(now, true)))
        assertEquals(ReminderPlan.Cancel, plan(task(ms(LocalDate.of(2025, 6, 10), 9), false)))
    }

    @Test
    fun doneTask_isCancelled() {
        assertEquals(ReminderPlan.Cancel, plan(task(now + 3_600_000, true, done = true)))
    }

    @Test
    fun onlyKeptCardsRemind() {
        val t = task(now + 3_600_000, true)
        assertEquals(ReminderPlan.Schedule(now + 3_600_000), plan(t, CardStatus.KEPT))
        assertEquals(ReminderPlan.Cancel, plan(t, CardStatus.ARCHIVED))
        assertEquals(ReminderPlan.Cancel, plan(t, CardStatus.INBOX))
        assertEquals(ReminderPlan.Cancel, plan(t, null))
    }

    @Test
    fun noDue_isCancelled() {
        assertEquals(ReminderPlan.Cancel, plan(task(null, false)))
    }

    @Test
    fun editedDue_givesTheNewTime() {
        val first = now + 3_600_000
        val second = now + 7_200_000
        assertEquals(ReminderPlan.Schedule(first), plan(task(first, true)))
        assertEquals(ReminderPlan.Schedule(second), plan(task(second, true)))
    }
}
