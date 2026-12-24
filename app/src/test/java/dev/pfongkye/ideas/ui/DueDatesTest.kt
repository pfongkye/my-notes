package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

class DueDatesTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val tokyo = ZoneId.of("Asia/Tokyo")

    @Test
    fun dateOnly_isNineLocalOnTheDay_inEveryZone() {
        val day = LocalDate.of(2026, 6, 3)
        assertEquals(LocalTime.of(9, 0), DueDates.timeOf(DueDates.dateOnly(day, paris), paris))
        assertEquals(day, DueDates.dateOf(DueDates.dateOnly(day, tokyo), tokyo))
    }

    @Test
    fun dateOnly_isDstSafe_acrossTheSpringChange() {
        // Paris changes to summer time on 2026-03-29 at 02:00. Nine local is 08:00 UTC before and 07:00 UTC after.
        val before = DueDates.dateOnly(LocalDate.of(2026, 3, 28), paris)
        val after = DueDates.dateOnly(LocalDate.of(2026, 3, 29), paris)
        assertEquals(23L * 3_600_000, after - before)
        assertEquals(LocalTime.of(9, 0), DueDates.timeOf(after, paris))
    }

    @Test
    fun isOverdue_withATime_comparesTheInstant() {
        val due = DueDates.withTime(LocalDate.of(2026, 6, 3), LocalTime.of(15, 30), paris)
        assertFalse(DueDates.isOverdue(due, true, due - 1, paris))
        assertTrue(DueDates.isOverdue(due, true, due + 1, paris))
    }

    @Test
    fun isOverdue_withoutATime_waitsForTheDayToEnd() {
        val due = DueDates.dateOnly(LocalDate.of(2026, 6, 3), paris)
        val lateSameDay = DueDates.withTime(LocalDate.of(2026, 6, 3), LocalTime.of(23, 59), paris)
        val nextDay = DueDates.withTime(LocalDate.of(2026, 6, 4), LocalTime.of(0, 1), paris)
        assertFalse(DueDates.isOverdue(due, false, lateSameDay, paris))
        assertTrue(DueDates.isOverdue(due, false, nextDay, paris))
    }

    @Test
    fun format_showsTheTimeOnlyWhenThereIsOne() {
        val due = DueDates.withTime(LocalDate.of(2026, 6, 3), LocalTime.of(15, 30), paris)
        assertEquals("Jun 3, 2026", DueDates.format(due, false, paris, Locale.US))
        assertTrue(DueDates.format(due, true, paris, Locale.US).startsWith("Jun 3, 2026, 3:30"))
    }

    @Test
    fun progress_isDoneOverTotal() {
        assertEquals("2/5", DueDates.progress(2, 5))
    }
}
