package dev.pfongkye.ideas.capture

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.expenses.ReceiptAnalysisScheduler
import dev.pfongkye.ideas.expenses.imports.ImportSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptShareActivityTest {
    private lateinit var context: Context
    private lateinit var container: dev.pfongkye.ideas.AppContainer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // The reading itself is not under test, so the worker never runs: only the queued work is checked.
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        container = (context as IdeasApp).container
        container.settings.setModuleEnabled("expenses", true)
    }

    private fun share(vararg uris: Uri): ReceiptShareActivity {
        val intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
        if (uris.size == 1) intent.putExtra(Intent.EXTRA_STREAM, uris[0]) else intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))
        val activity = Robolectric.buildActivity(ReceiptShareActivity::class.java, intent).create().get()
        // The import runs on the main looper and the IO dispatcher: wait for the activity to finish itself.
        val deadline = System.currentTimeMillis() + 10_000
        while (!activity.isFinishing && System.currentTimeMillis() < deadline) {
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
        return activity
    }

    private fun uri(name: String, bytes: ByteArray): Uri {
        val uri = Uri.parse("content://dev.pfongkye.test/$name")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        return uri
    }

    @Test
    fun sharingTwoPdfsCreatesTwoPendingReceiptsAndQueuesTheirReading() = runBlocking {
        val activity = share(uri("a.pdf", "%PDF-1.4 a".toByteArray()), uri("b.pdf", "%PDF-1.4 b".toByteArray()))
        assertTrue(activity.isFinishing)
        val pending = container.expenses.dao.runningPendingReceipts()
        assertEquals(2, pending.size)
        assertTrue(pending.all { it.contentHash != null })
        val work = WorkManager.getInstance(context)
        for (p in pending) assertEquals(1, work.getWorkInfosForUniqueWork(ReceiptAnalysisScheduler.workName(p.id)).get().size)
        assertEquals("2 receipts imported, reading in background", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun anUnsupportedFileCreatesNothing() = runBlocking {
        val before = container.expenses.dao.runningPendingReceipts().size
        share(uri("notes.txt", "hello".toByteArray()))
        assertEquals(before, container.expenses.dao.runningPendingReceipts().size)
        assertEquals("Unsupported file skipped", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun theSummaryTextNamesEachKindOfResult() {
        val text = ReceiptShareActivity.summaryText(context, ImportSummary(imported = 1, duplicates = 2, unsupported = 1))
        assertEquals("1 receipt imported, reading in background. 2 already imported. Unsupported file skipped", text)
    }

    @Test
    fun withTheExpensesModuleOffNothingIsImported() = runBlocking {
        container.settings.setModuleEnabled("expenses", false)
        val before = container.expenses.dao.runningPendingReceipts().size
        val activity = share(uri("c.pdf", "%PDF-1.4 c".toByteArray()))
        assertTrue(activity.isFinishing)
        assertEquals(before, container.expenses.dao.runningPendingReceipts().size)
    }
}
