package dev.pfongkye.ideas.expenses.bank

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pfongkye.ideas.expenses.ExpenseNotifier
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BankSyncWorkerTest {
    private lateinit var context: Context
    private val original = BankSyncWorker.runnerProvider
    private val settings = InMemoryBankSyncSettings()
    private val now = Instant.parse("2026-03-14T10:00:00Z")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun tearDown() {
        BankSyncWorker.runnerProvider = original
    }

    private fun runWith(connection: BankConnection, sync: suspend () -> SyncResult, attempt: Int = 0): ListenableWorker.Result {
        val notifier = ExpenseNotifier(context)
        BankSyncWorker.runnerProvider = {
            BankSyncRunner(
                InMemoryBankConnectionStore(connection), settings,
                object : BankSyncNotifier {
                    override fun newDrafts(count: Int) = notifier.notifyBankDrafts(count)

                    override fun reconnect() = notifier.notifyBankReconnect()
                },
                Clock.fixed(now, ZoneOffset.UTC), ZoneOffset.UTC, sync,
            )
        }
        return kotlinx.coroutines.runBlocking {
            TestListenableWorkerBuilder<BankSyncWorker>(context).setRunAttemptCount(attempt).build().doWork()
        }
    }

    private val live = BankConnection(applicationId = "a", sessionId = "s", consentExpiresAtMillis = now.toEpochMilli() + 30 * 86_400_000L)
    private fun posted() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun newDraftsPostOneNotificationOnTheBankChannel() {
        assertEquals(ListenableWorker.Result.success(), runWith(live, { SyncResult(ImportCounts(created = 3), 1, 0) }))
        val n = posted().single()
        assertEquals(ExpenseNotifier.BANK_CHANNEL_ID, n.channelId)
        assertTrue(shadowOf(n).contentText.toString().contains("3"))
    }

    @Test
    fun noNewDraftsPostNothing() {
        assertEquals(ListenableWorker.Result.success(), runWith(live, { SyncResult(ImportCounts(unchanged = 3), 1, 0) }))
        assertTrue(posted().isEmpty())
    }

    @Test
    fun withoutThePermissionTheSyncStillSucceedsAndPostsNothing() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(ListenableWorker.Result.success(), runWith(live, { SyncResult(ImportCounts(created = 1), 1, 0) }))
        assertTrue(posted().isEmpty())
    }

    @Test
    fun anEndedConsentPostsTheReconnectNoticeInsteadOfSyncing() {
        var called = false
        val ended = live.copy(consentExpiresAtMillis = now.toEpochMilli() - 1)
        assertEquals(ListenableWorker.Result.success(), runWith(ended, { called = true; SyncResult(ImportCounts(), 0, 0) }))
        assertTrue(!called)
        assertEquals(1, posted().size)
        assertEquals(context.getString(dev.pfongkye.ideas.R.string.bank_notice_reconnect_title), shadowOf(posted().single()).contentTitle.toString())
    }

    @Test
    fun aNetworkFailureIsRetriedThreeTimesThenLeftToTheNextPeriod() {
        val fail: suspend () -> SyncResult = { throw BankException.Network(java.io.IOException()) }
        assertEquals(ListenableWorker.Result.retry(), runWith(live, fail, attempt = 0))
        assertEquals(ListenableWorker.Result.retry(), runWith(live, fail, attempt = 2))
        assertEquals(ListenableWorker.Result.success(), runWith(live, fail, attempt = 3))
    }

    @Test
    fun aRefusedKeyIsNotRetried() {
        assertEquals(ListenableWorker.Result.success(), runWith(live, { throw BankException.Unauthorized(401) }))
    }

    @Test
    fun theScheduleIsOneUniquePeriodicWorkWithANetworkConstraintAndTheRightInterval() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val schedule = WorkManagerBankSyncSchedule(context)
        val work = WorkManager.getInstance(context)
        schedule.schedule(1)
        schedule.schedule(4)
        val infos = work.getWorkInfosForUniqueWork(BankSyncWorker.WORK_NAME).get()
        assertEquals(1, infos.size)
        val info = infos.single()
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        assertEquals(TimeUnit.HOURS.toMillis(6), info.periodicityInfo?.repeatIntervalMillis)
        schedule.schedule(2)
        assertEquals(TimeUnit.HOURS.toMillis(12), work.getWorkInfosForUniqueWork(BankSyncWorker.WORK_NAME).get().single().periodicityInfo?.repeatIntervalMillis)
        schedule.cancel()
        assertTrue(work.getWorkInfosForUniqueWork(BankSyncWorker.WORK_NAME).get().all { it.state.isFinished })
    }
}
