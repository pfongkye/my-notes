package dev.pfongkye.ideas.expenses.bank

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BankSyncRunnerTest {
    private class Notices(var allowed: Boolean = true) : BankSyncNotifier {
        val drafts = mutableListOf<Int>()
        var reconnects = 0

        override fun newDrafts(count: Int): Boolean {
            if (allowed) drafts += count
            return allowed
        }

        override fun reconnect(): Boolean {
            if (allowed) reconnects++
            return allowed
        }
    }

    private val start = Instant.parse("2026-03-14T10:00:00Z")
    private var millis = start.toEpochMilli()
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId) = this

        override fun instant(): Instant = Instant.ofEpochMilli(millis)
    }
    private val settings = InMemoryBankSyncSettings()
    private val notices = Notices()
    private var calls = 0
    private var next: () -> SyncResult = { SyncResult(ImportCounts(created = 2), 1, 0) }
    private var connection = BankConnection(applicationId = "a", sessionId = "s", consentExpiresAtMillis = start.toEpochMilli() + 30 * 86_400_000L)
    private val store get() = InMemoryBankConnectionStore(connection)
    private val runner get() = BankSyncRunner(store, settings, notices, clock, ZoneOffset.UTC) { calls++; next() }

    @Test
    fun newDraftsAreAnnouncedAndTheRunIsCounted() = runBlocking {
        val outcome = runner.run()
        assertTrue(outcome is BankRunOutcome.Synced && outcome.notified)
        assertEquals(listOf(2), notices.drafts)
        assertEquals(1, settings.backgroundRuns(start.epochSecond / 86_400))
        assertEquals(millis, settings.lastSyncAt)
    }

    @Test
    fun nothingNewMeansNoNotification() = runBlocking {
        next = { SyncResult(ImportCounts(updated = 1, unchanged = 3), 1, 0) }
        val outcome = runner.run() as BankRunOutcome.Synced
        assertFalse(outcome.notified)
        assertTrue(notices.drafts.isEmpty())
    }

    @Test
    fun noMoreThanFourBackgroundRunsADay() = runBlocking {
        repeat(4) { assertTrue(runner.run() is BankRunOutcome.Synced) }
        assertEquals(BankRunOutcome.DailyLimit, runner.run())
        assertEquals(4, calls)
        // The next day the count starts again.
        millis += 86_400_000L
        assertTrue(runner.run() is BankRunOutcome.Synced)
    }

    @Test
    fun notConnectedDoesNothing() = runBlocking {
        connection = BankConnection()
        assertEquals(BankRunOutcome.NotConnected, runner.run())
        assertEquals(0, calls)
    }

    @Test
    fun anEndedConsentPostsTheReconnectNoticeOnceADay() = runBlocking {
        connection = connection.copy(consentExpiresAtMillis = millis - 1)
        assertEquals(BankRunOutcome.Reconnect(true), runner.run())
        assertEquals(BankRunOutcome.Reconnect(false), runner.run())
        assertEquals(1, notices.reconnects)
        assertEquals(0, calls)
        millis += 25 * 3_600_000L
        assertEquals(BankRunOutcome.Reconnect(true), runner.run())
        assertEquals(2, notices.reconnects)
    }

    @Test
    fun aConsentThatTheBankEndedMidSyncAlsoAsksToReconnect() = runBlocking {
        next = { throw BankException.ConsentExpired() }
        assertEquals(BankRunOutcome.Reconnect(true), runner.run())
        assertEquals(1, notices.reconnects)
    }

    @Test
    fun withoutTheNotificationPermissionTheNoticeIsTriedAgainNextRun() = runBlocking {
        notices.allowed = false
        connection = connection.copy(consentExpiresAtMillis = millis - 1)
        assertEquals(BankRunOutcome.Reconnect(false), runner.run())
        assertEquals(null, settings.lastReconnectNoticeAt)
        notices.allowed = true
        assertEquals(BankRunOutcome.Reconnect(true), runner.run())
    }

    @Test
    fun aNetworkFailureIsRetriedAndDoesNotUseARun() = runBlocking {
        next = { throw BankException.Network(java.io.IOException()) }
        assertTrue(runner.run() is BankRunOutcome.Retry)
        assertEquals(0, settings.backgroundRuns(start.epochSecond / 86_400))
        assertEquals(null, settings.lastSyncAt)
    }

    @Test
    fun aServerErrorIsRetriedButARateLimitAndABadKeyWaitForTheNextPeriod() = runBlocking {
        next = { throw BankException.Http(503) }
        assertTrue(runner.run() is BankRunOutcome.Retry)
        next = { throw BankException.RateLimited() }
        assertTrue(runner.run() is BankRunOutcome.Failed)
        next = { throw BankException.Unauthorized(401) }
        assertTrue(runner.run() is BankRunOutcome.Failed)
        assertEquals(3, settings.backgroundRuns(start.epochSecond / 86_400))
    }

    @Test
    fun frequencyBecomesAnIntervalOfAtLeastSixHours() {
        assertEquals(listOf(24L, 12L, 8L, 6L), (1..4).map { BankSyncPolicy.intervalHours(it) })
        assertEquals(6L, BankSyncPolicy.intervalHours(10))
        assertEquals(24L, BankSyncPolicy.intervalHours(0))
        assertEquals(1, BankSyncPolicy.clampPerDay(-3))
        assertEquals(4, BankSyncPolicy.clampPerDay(99))
    }
}
