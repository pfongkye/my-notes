package dev.pfongkye.ideas.tasks

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DateResolverTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val newYork = ZoneId.of("America/New_York")

    /** Tuesday 2025-06-03 15:20 in [zone]. */
    private fun capture(zone: ZoneId = paris) = ZonedDateTime.of(2025, 6, 3, 15, 20, 0, 0, zone).toInstant()

    private fun local(res: ResolvedDate?, zone: ZoneId = paris): LocalDateTime =
        Instant.ofEpochMilli(res!!.epochMs).atZone(zone).toLocalDateTime()

    private fun resolve(due: String?, text: String?, zone: ZoneId = paris, at: Instant = capture(zone)) = DateResolver.resolve(due, text, at, zone)

    @Test
    fun isoDateIsDayOnlyAtNineLocal() {
        val r = resolve("2025-06-10", null)!!
        assertFalse(r.hasTime)
        assertEquals(LocalDateTime.of(2025, 6, 10, 9, 0), local(r))
    }

    @Test
    fun isoDateTimeUsesTheDeviceZone() {
        val paris10 = resolve("2025-06-10T15:30", null, paris)!!
        val ny10 = resolve("2025-06-10T15:30", null, newYork)!!
        assertTrue(paris10.hasTime)
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 30), local(paris10))
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 30), local(ny10, newYork))
        assertEquals(6 * 3600_000L, ny10.epochMs - paris10.epochMs)
    }

    @Test
    fun isoWithSpaceSecondsAndMidnight() {
        assertEquals(LocalDateTime.of(2025, 6, 10, 8, 5), local(resolve("2025-06-10 08:05", null)))
        assertEquals(LocalDateTime.of(2025, 6, 10, 8, 5, 30), local(resolve("2025-06-10T08:05:30", null)))
        // T00:00 is how models write "that day".
        val midnight = resolve("2025-06-10T00:00", null)!!
        assertFalse(midnight.hasTime)
        assertEquals(LocalDateTime.of(2025, 6, 10, 9, 0), local(midnight))
    }

    @Test
    fun isoWithOffsetIsKeptAsAnInstant() {
        val r = resolve("2025-06-10T12:00:00Z", null)!!
        assertTrue(r.hasTime)
        assertEquals(Instant.parse("2025-06-10T12:00:00Z").toEpochMilli(), r.epochMs)
        assertEquals(Instant.parse("2025-06-10T12:00:00Z").toEpochMilli(), resolve("2025-06-10T14:00:00+02:00", null)!!.epochMs)
    }

    @Test
    fun tomorrowAndDemain() {
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(resolve(null, "tomorrow")))
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(resolve("", "Demain")))
        assertFalse(resolve(null, "demain")!!.hasTime)
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(resolve(null, "après-demain")))
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(resolve(null, "the day after tomorrow")))
        assertEquals(LocalDateTime.of(2025, 6, 3, 9, 0), local(resolve(null, "aujourd'hui")))
    }

    @Test
    fun nextTuesdayAtThreePm() {
        // The capture is on a Tuesday: the next Tuesday is a week later.
        val r = resolve(null, "next Tuesday at 3pm")!!
        assertTrue(r.hasTime)
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 0), local(r))
    }

    @Test
    fun mardiProchainAQuinzeHeures() {
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 0), local(resolve(null, "mardi prochain à 15h")))
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 30), local(resolve(null, "mardi à 15h30")))
        assertEquals(LocalDateTime.of(2025, 6, 6, 9, 0), local(resolve(null, "vendredi")))
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(resolve(null, "Wednesday")))
    }

    @Test
    fun inNDaysHoursWeeks() {
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(resolve(null, "dans 2 jours")))
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(resolve(null, "in two days")))
        assertEquals(LocalDateTime.of(2025, 6, 17, 9, 0), local(resolve(null, "in 2 weeks")))
        assertEquals(LocalDateTime.of(2025, 6, 10, 9, 0), local(resolve(null, "dans une semaine")))
        val hours = resolve(null, "in 3 hours")!!
        assertTrue(hours.hasTime)
        assertEquals(capture().toEpochMilli() + 3 * 3600_000L, hours.epochMs)
        assertEquals(capture().toEpochMilli() + 90 * 60_000L, resolve(null, "dans 90 minutes")!!.epochMs)
    }

    @Test
    fun dayMonthDates() {
        assertEquals(LocalDateTime.of(2025, 6, 24, 9, 0), local(resolve(null, "24/06")))
        assertEquals(LocalDateTime.of(2025, 7, 5, 9, 0), local(resolve(null, "5/7/2025")))
        assertEquals(LocalDateTime.of(2025, 6, 24, 18, 30), local(resolve(null, "24/06 à 18h30")))
        assertEquals(LocalDateTime.of(2025, 12, 25, 9, 0), local(resolve(null, "December 25")))
        assertEquals(LocalDateTime.of(2025, 8, 15, 9, 0), local(resolve(null, "le 15 août")))
        // A day already past this year is next year.
        assertEquals(LocalDateTime.of(2026, 1, 10, 9, 0), local(resolve(null, "10/01")))
        assertNull(resolve(null, "31/02/2026"))
        assertNull(resolve(null, "45/13"))
    }

    @Test
    fun aTimeAloneIsTheNextTimeTheClockShowsIt() {
        assertEquals(LocalDateTime.of(2025, 6, 3, 17, 0), local(resolve(null, "at 5pm")))
        // 9:00 already passed today (the capture is at 15:20).
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(resolve(null, "à 9h")))
        assertEquals(LocalDateTime.of(2025, 6, 3, 16, 45), local(resolve(null, "16:45")))
    }

    @Test
    fun aStaleModelDateIsNotTrusted() {
        // The model guessed last year. The phrase wins.
        val r = resolve("2024-06-04", "tomorrow")
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(r))
        // Without a phrase there is nothing to fall back on.
        assertNull(resolve("2024-06-04", null))
        assertNull(resolve("2025-06-01T10:00", ""))
        // Yesterday evening is within a day of a capture at 15:20 only for a timed date.
        assertNotNull(resolve("2025-06-02T16:00", null))
        assertNotNull(resolve("2025-06-02", null))
        assertNull(resolve("2025-06-01", null))
    }

    @Test
    fun aWrongIsoFallsBackToThePhrase() {
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 0), local(resolve("next tuesday", "next Tuesday at 3pm")))
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(resolve("2025-13-45", "demain")))
    }

    @Test
    fun garbageIsNull() {
        assertNull(resolve(null, null))
        assertNull(resolve("", ""))
        assertNull(resolve("soon", "whenever"))
        assertNull(resolve("32/13/99999", null))
        assertNull(resolve("\u0000\u0001", "????"))
    }

    @Test
    fun dstChangeDayKeepsTheWallClockTime() {
        // Paris moves to summer time on Sunday 2025-03-30 at 02:00. Captured Friday 28 March.
        val at = ZonedDateTime.of(2025, 3, 28, 10, 0, 0, 0, paris).toInstant()
        val r = DateResolver.resolve(null, "dimanche à 15h", at, paris)!!
        assertEquals(LocalDateTime.of(2025, 3, 30, 15, 0), local(r))
        // 15:00 on that Sunday is UTC+2.
        assertEquals(Instant.parse("2025-03-30T13:00:00Z").toEpochMilli(), r.epochMs)
        // A day-only task on the next day is 09:00 local, one hour earlier in UTC than the day before.
        val before = DateResolver.resolve("2025-03-29", null, at, paris)!!
        val after = DateResolver.resolve("2025-03-31", null, at, paris)!!
        assertEquals(Instant.parse("2025-03-29T08:00:00Z").toEpochMilli(), before.epochMs)
        assertEquals(Instant.parse("2025-03-31T07:00:00Z").toEpochMilli(), after.epochMs)
        // A time inside the skipped hour moves forward instead of failing.
        assertNotNull(DateResolver.resolve("2025-03-30T02:30", null, at, paris))
        // Tomorrow across the change: a day later in wall clock time, not 24 hours.
        val sat = ZonedDateTime.of(2025, 3, 29, 20, 0, 0, 0, paris).toInstant()
        assertEquals(LocalDateTime.of(2025, 3, 30, 8, 0), local(DateResolver.resolve(null, "demain à 8h", sat, paris)))
    }

    @Test
    fun theZoneOfTheDeviceDecidesTheDay() {
        // 02:00 UTC on June 4 is still June 3 in New York, so "tomorrow" is June 4 there.
        val at = Instant.parse("2025-06-04T02:00:00Z")
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(DateResolver.resolve(null, "tomorrow", at, newYork), newYork))
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(DateResolver.resolve(null, "tomorrow", at, ZoneId.of("UTC")), ZoneId.of("UTC")))
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 0), local(resolve(null, "next Tuesday at 3pm", newYork), newYork))
    }
}
