package dev.pfongkye.ideas.tasks

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardKind
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.CardTaskEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CalendarIntentsTest {
    private val zone = ZoneId.of("Europe/Paris")
    private val day = LocalDate.of(2026, 6, 3)
    private val at1530 = day.atTime(LocalTime.of(15, 30)).atZone(zone).toInstant().toEpochMilli()
    private val at0900 = day.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
    private val utcMidnight = day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val hour = 3_600_000L
    private val dayMs = 24 * hour

    private fun card(
        summary: String = "Before leaving on Friday.",
        body: String = "Long body",
        start: Long? = null,
        end: Long? = null,
        allDay: Boolean = false,
    ) = CardEntity(
        "1", "Weekend trip", summary, body, CardStatus.KEPT, 0, 0, "", "structure.v3",
        kind = CardKind.TODO, eventStartAt = start, eventEndAt = end, eventAllDay = allDay,
    )

    private fun task(dueAt: Long?, hasTime: Boolean, text: String = "Call the plumber") =
        CardTaskEntity("t", "1", text, false, dueAt, hasTime, 0, 0)

    @Test
    fun timedTaskBecomesAnInsertIntentWithAnHour() {
        val spec = CalendarIntents.forTask(card(), task(at1530, true), zone)!!
        val intent = CalendarIntents.toIntent(spec)
        assertEquals(Intent.ACTION_INSERT, intent.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, intent.data)
        assertEquals(at1530, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(at1530 + hour, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
        assertFalse(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true))
        assertEquals("Call the plumber", intent.getStringExtra(CalendarContract.Events.TITLE))
        assertEquals("Weekend trip\n\nBefore leaving on Friday.", intent.getStringExtra(CalendarContract.Events.DESCRIPTION))
    }

    @Test
    fun dateOnlyTaskIsAllDayAtUtcMidnight() {
        val intent = CalendarIntents.toIntent(CalendarIntents.forTask(card(), task(at0900, false), zone)!!)
        assertTrue(intent.getBooleanExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, false))
        assertEquals(utcMidnight, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, -1))
        assertEquals(utcMidnight + dayMs, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, -1))
    }

    @Test
    fun taskWithoutDateGivesNothing() {
        assertNull(CalendarIntents.forTask(card(), task(null, false), zone))
    }

    @Test
    fun cardEventWithAnEnd() {
        val end = at1530 + 2 * hour
        val spec = CalendarIntents.forCard(card(start = at1530, end = end), zone)!!
        assertEquals("Weekend trip", spec.title)
        assertEquals("Before leaving on Friday.", spec.description)
        assertEquals(at1530, spec.beginMs)
        assertEquals(end, spec.endMs)
        assertFalse(spec.allDay)
    }

    @Test
    fun cardEventWithoutEndOrWithEarlierEndLastsAnHour() {
        assertEquals(at1530 + hour, CalendarIntents.forCard(card(start = at1530), zone)!!.endMs)
        assertEquals(at1530 + hour, CalendarIntents.forCard(card(start = at1530, end = at1530 - hour), zone)!!.endMs)
    }

    @Test
    fun allDayCardEventCoversTheLastDay() {
        val spec = CalendarIntents.forCard(card(start = at0900, end = at0900 + dayMs, allDay = true), zone)!!
        assertTrue(spec.allDay)
        assertEquals(utcMidnight, spec.beginMs)
        assertEquals(utcMidnight + 2 * dayMs, spec.endMs)
    }

    @Test
    fun cardWithoutEventDatesGivesNothing() {
        assertNull(CalendarIntents.forCard(card(), zone))
    }

    @Test
    fun longDescriptionIsTruncated() {
        val spec = CalendarIntents.forTask(card(summary = "x".repeat(2000)), task(at1530, true), zone)!!
        assertEquals(CalendarIntents.DESCRIPTION_MAX, spec.description.length)
        assertTrue(spec.description.endsWith("\u2026"))
    }

    @Test
    fun summaryFallsBackToBody() {
        val spec = CalendarIntents.forTask(card(summary = ""), task(at1530, true), zone)!!
        assertEquals("Weekend trip\n\nLong body", spec.description)
    }

    @Test
    fun startOpensTheInsertIntent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val spec = CalendarIntents.forTask(card(), task(at1530, true), zone)!!
        assertTrue(CalendarIntents.start(context, spec))
        val started = shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals(Intent.ACTION_INSERT, started.action)
        assertEquals(CalendarContract.Events.CONTENT_URI, started.data)
    }

    @Test
    fun missingCalendarAppReturnsFalseInsteadOfCrashing() {
        val none = object : ContextWrapper(ApplicationProvider.getApplicationContext<Context>()) {
            override fun startActivity(intent: Intent) = throw ActivityNotFoundException("no calendar")
        }
        val spec = CalendarIntents.forTask(card(), task(at1530, true), zone)!!
        assertFalse(CalendarIntents.start(none, spec))
    }

    @Test
    fun manifestRequestsNoCalendarPermission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val requested = info.requestedPermissions?.toList().orEmpty()
        assertTrue(requested.none { it.contains("CALENDAR") })
    }
}
