package dev.pfongkye.ideas.expenses.imports

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.expenses.ExpenseRepository
import dev.pfongkye.ideas.expenses.ReceiptStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReceiptFolderTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var context: Context
    private lateinit var db: IdeasDatabase
    private lateinit var repo: ExpenseRepository
    private lateinit var importer: ReceiptImporter
    private val lister = FakeLister()
    private val store = MemoryFolderStore()
    private val queued = mutableListOf<String>()
    private lateinit var scanner: ReceiptFolderScanner

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, IdeasDatabase::class.java).allowMainThreadQueries().build()
        val receipts = ReceiptStore(tmp.newFolder("receipts"))
        repo = ExpenseRepository(db.expenseDao(), receipts) { "EUR" }
        importer = ReceiptImporter(repo, receipts, { queued += it })
        store.treeUri = "content://tree/receipts"
        store.status = ReceiptFolderStatus.OK
        scanner = ReceiptFolderScanner(store, lister, importer) { 1234L }
    }

    @After
    fun tearDown() = db.close()

    private fun scan() = runBlocking { scanner.scan() }

    private fun summary(result: ScanResult) = (result as ScanResult.Done).summary

    @Test
    fun onlyNewFilesAreImportedAndAnUnchangedFileIsNotOpenedAgain() {
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("a"))
        assertEquals(ImportSummary(imported = 1), summary(scan()))
        lister.put("2", "b.jpg", "image/jpeg", imageBytes("b"))
        lister.calls.clear()
        assertEquals(ImportSummary(imported = 1), summary(scan()))
        assertEquals(listOf("list", "open:2"), lister.calls)
        assertEquals(2, queued.size)
        assertEquals(1234L, store.lastCheckAt)
        assertEquals(ImportSummary(imported = 1), store.lastResult)
        assertEquals(ReceiptFolderStatus.OK, store.status)
    }

    @Test
    fun theSameContentUnderAnotherNameOrDateIsRecognisedByItsHash() {
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("same"), modified = 1)
        scan()
        lister.put("9", "a (1).pdf", "application/pdf", pdfBytes("same"), modified = 5)
        assertEquals(ImportSummary(duplicates = 1), summary(scan()))
        assertEquals(1, queued.size)
    }

    @Test
    fun aReceiptDiscardedByTheUserDoesNotComeBackAndNoSeenMemoryIsNeeded() {
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("gone"))
        scan()
        runBlocking { db.expenseDao().deletePendingReceipt(db.expenseDao().runningPendingReceipts().single().id) }
        store.seen = emptySet()
        assertEquals(ImportSummary(duplicates = 1), summary(scan()))
        assertEquals(1, queued.size)
    }

    @Test
    fun aSubfolderIsIgnoredAndItsFilesAreNotListed() {
        lister.put("d", "archive", "vnd.android.document/directory", ByteArray(0), dir = true)
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("a"))
        assertEquals(ImportSummary(imported = 1), summary(scan()))
        assertFalse("open:d" in lister.calls)
    }

    @Test
    fun theNameFilterIsACaseInsensitiveSubstringAndOtherTypesAreIgnoredQuietly() {
        store.nameFilter = "intermarche"
        lister.put("1", "Ticket_INTERMARCHE_12.pdf", "application/pdf", pdfBytes("a"))
        lister.put("2", "holiday.pdf", "application/pdf", pdfBytes("b"))
        lister.put("3", "intermarche.txt", "text/plain", "x".toByteArray())
        assertEquals(ImportSummary(imported = 1), summary(scan()))
        assertEquals(listOf("list", "open:1"), lister.calls)
    }

    @Test
    fun aLostPermissionNeedsARepickAndImportsNothing() {
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("a"))
        lister.permission = false
        assertEquals(ScanResult.NeedsRepick, scan())
        assertEquals(ReceiptFolderStatus.NEEDS_REPICK, store.status)
        assertTrue(queued.isEmpty())
        assertTrue(lister.calls.isEmpty())
    }

    @Test
    fun aSecurityExceptionWhileListingNeedsARepick() {
        lister.throwOnList = true
        assertEquals(ScanResult.NeedsRepick, scan())
        assertEquals(ReceiptFolderStatus.NEEDS_REPICK, store.status)
    }

    @Test
    fun noFolderMeansNothingToDo() {
        store.treeUri = null
        assertEquals(ScanResult.NotSet, scan())
        assertTrue(lister.calls.isEmpty())
    }

    @Test
    fun theUsersFilesAreOnlyListedAndRead() {
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("a"), modified = 77)
        val before = lister.files.getValue("1")
        scan()
        scan()
        assertTrue(lister.calls.all { it == "list" || it.startsWith("open:") })
        assertEquals(before, lister.files.getValue("1"))
        assertEquals(77L, lister.files.getValue("1").first.lastModified)
    }

    @Test
    fun theControllerPicksAndClearsAndOnlySchedulesWhileTheSwitchIsOn() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        val work = WorkManager.getInstance(context)
        val controller = ReceiptFolderController(store, scanner, lister, WorkManagerReceiptFolderSchedule(context))
        fun infos() = work.getWorkInfosForUniqueWork(ReceiptFolderWorker.WORK_NAME).get()

        controller.pick("content://tree/other")
        assertEquals(listOf("content://tree/other"), lister.persisted)
        assertEquals(listOf("content://tree/receipts"), lister.released)
        assertTrue(infos().isEmpty())

        controller.setAuto(true)
        assertEquals(1, infos().size)
        assertTrue(controller.state.value.autoCheck)
        controller.setAuto(false)
        assertTrue(infos().single().state.isFinished)

        controller.setAuto(true)
        controller.clear()
        assertNull(controller.state.value.treeUri)
        assertFalse(controller.state.value.autoCheck)
        assertTrue(infos().all { it.state.isFinished })
    }

    @Test
    fun theOpenScanRunsOncePerProcess() = runBlocking {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        lister.put("1", "a.pdf", "application/pdf", pdfBytes("a"))
        val controller = ReceiptFolderController(store, scanner, lister, WorkManagerReceiptFolderSchedule(context))
        assertEquals(ImportSummary(imported = 1), ((controller.scanOnAppOpen()) as ScanResult.Done).summary)
        assertNull(controller.scanOnAppOpen())
        assertEquals(ImportSummary(imported = 0), (controller.checkNow() as ScanResult.Done).summary)
    }

    @Test
    fun theWorkIsPeriodicEvery12HoursAndNeedsABatteryThatIsNotLow() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
        WorkManagerReceiptFolderSchedule(context).schedule()
        WorkManagerReceiptFolderSchedule(context).schedule()
        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(ReceiptFolderWorker.WORK_NAME).get()
        assertEquals(1, infos.size)
        val info = infos.single()
        assertTrue(info.constraints.requiresBatteryNotLow())
        assertFalse(info.constraints.requiresCharging())
        assertEquals(TimeUnit.HOURS.toMillis(12), info.periodicityInfo!!.repeatIntervalMillis)
    }
}
