package dev.pfongkye.ideas.backup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FakeStore : BackupFolderStore {
    override var folder: String? = null
    override var lastBackupAt: Long? = null
    override var dismissedJobId: String? = null
}

private class FakeAccess : FolderAccess {
    var persistError: String? = null
    var access = true
    var listing: List<BackupFileInfo> = emptyList()
    var listFails = false
    var manifest: BackupManifest? = manifest()
    var deleted = mutableListOf<String>()
    var deleteWorks = true

    override fun persist(tree: String) = persistError
    override fun hasAccess(tree: String) = access
    override fun authority(tree: String) = "com.google.android.apps.docs.storage"
    override fun providerLabel(tree: String) = "Drive"
    override fun list(tree: String): List<BackupFileInfo> = if (listFails) throw java.io.IOException("offline") else listing
    override fun delete(tree: String, name: String): Boolean { deleted += name; return deleteWorks }
    override fun peekManifest(tree: String?, source: RestoreSource) = manifest
}

/** Applies the "one job at a time" rule the way WorkManager's unique work does. */
private class FakeJobs : BackupJobs {
    val state = MutableStateFlow<JobStatus>(JobStatus.Idle)
    override val status: Flow<JobStatus> = state
    val started = mutableListOf<String>()
    var cancelled = 0

    private fun running() = state.value is JobStatus.Running

    override fun startBackup(tree: String): StartResult {
        if (running()) return StartResult.BUSY
        started += "backup:$tree"
        state.value = JobStatus.Running(JobKind.BACKUP, JobPhase.PREPARING)
        return StartResult.STARTED
    }

    override fun startRestore(source: RestoreSource, tree: String?): StartResult {
        if (running()) return StartResult.BUSY
        started += "restore:${source.encode()}"
        state.value = JobStatus.Running(JobKind.RESTORE, JobPhase.PREPARING)
        return StartResult.STARTED
    }

    override fun cancel() { cancelled++; state.value = JobStatus.Finished("j", JobKind.BACKUP, JobOutcome.Cancelled) }
}

private class FakeLibrary(var counts: ManifestCounts = ManifestCounts(5, 3, 7), var recording: Boolean = false) : LibraryInfo {
    override fun counts() = counts
    override fun isRecording() = recording
}

private fun manifest(schema: Int = 3, format: Int = BackupManifest.FORMAT_VERSION) = BackupManifest(
    formatVersion = format, appVersionName = "0.9", appVersionCode = 9, schemaVersion = schema, createdAt = 1000,
    counts = ManifestCounts(10, 4, 12), files = listOf(ManifestFile("database/ideas.db", 100, "ab")),
)

class BackupControllerTest {
    private val day = 24L * 60 * 60 * 1000
    private val now = 100 * day
    private lateinit var store: FakeStore
    private lateinit var access: FakeAccess
    private lateinit var jobs: FakeJobs
    private lateinit var library: FakeLibrary
    private lateinit var c: BackupController

    @Before
    fun setUp() {
        store = FakeStore().apply { folder = "content://tree/1" }
        access = FakeAccess()
        jobs = FakeJobs()
        library = FakeLibrary()
        c = BackupController(store, access, jobs, library, appSchemaVersion = 3, clock = { now })
        c.refresh()
    }

    private val s get() = c.state.value

    @Test
    fun refresh_listsBackupsNewestFirst_hidesForeignFiles_andShowsProvider() {
        access.listing = listOf(
            BackupFileInfo("ideas-backup-20250101-100000.zip", 10, 1),
            BackupFileInfo("ideas-backup-20250301-100000.zip", 20, 2),
            BackupFileInfo("ideas-backup-20250301-100000.zip.part", 5, 3),
            BackupFileInfo("notes.txt", 5, 4),
        )
        c.refresh()
        assertEquals(listOf("ideas-backup-20250301-100000.zip", "ideas-backup-20250101-100000.zip"), s.backups.map { it.name })
        assertEquals("Drive", s.folder?.providerLabel)
        assertEquals(FolderPermission.KEPT, s.folder?.permission)
    }

    @Test
    fun noFolder_backupNeedsAFolder() {
        store.folder = null
        c.refresh()
        c.startBackup()
        assertEquals(Notice.NO_FOLDER, s.notice)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun lostPermission_isShown_andBlocksBackup() {
        access.access = false
        c.refresh()
        assertEquals(FolderPermission.LOST, s.folder?.permission)
        c.startBackup()
        assertEquals(Notice.FOLDER_LOST, s.notice)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun unlistableFolder_isReportedWithDetail() {
        access.listFails = true
        c.refresh()
        assertEquals(Notice.FOLDER_ERROR, s.notice)
        assertTrue(s.noticeDetail!!.contains("offline"))
    }

    @Test
    fun backupNow_startsTheJob() {
        c.startBackup()
        assertEquals(listOf("backup:content://tree/1"), jobs.started)
        assertNull(s.notice)
    }

    @Test
    fun noRestoreWhileBackupRuns_andNoBackupWhileRestoreRuns() {
        c.startBackup()
        c.onJobStatus(jobs.state.value)
        c.requestRestore(RestoreSource.InFolder("ideas-backup-20250101-100000.zip"))
        assertEquals(Notice.BUSY, s.notice)
        assertNull(s.plan)
        c.startBackup()
        assertEquals(1, jobs.started.size)

        // The other direction: a restore is running, a backup is refused.
        val j2 = FakeJobs()
        val c2 = BackupController(store, access, j2, library, 3, { now })
        c2.refresh()
        c2.requestRestore(RestoreSource.InFolder("x.zip"))
        c2.confirmRestore()
        c2.onJobStatus(j2.state.value)
        c2.startBackup()
        assertEquals(Notice.BUSY, c2.state.value.notice)
        assertEquals(listOf("restore:folder:x.zip"), j2.started)
    }

    @Test
    fun jobsLayerRefusal_isReportedEvenIfTheScreenDidNotKnow() {
        jobs.state.value = JobStatus.Running(JobKind.RESTORE, JobPhase.APPLYING)
        c.startBackup()
        assertEquals(Notice.BUSY, s.notice)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun restoreNeedsConfirmation_withCountsOfBothLibraries() {
        c.requestRestore(RestoreSource.InFolder("b.zip"))
        val plan = s.plan!!
        assertEquals(ManifestCounts(10, 4, 12), plan.manifest.counts)
        assertEquals(ManifestCounts(5, 3, 7), plan.current)
        assertEquals(SchemaDecision.CURRENT, plan.schema)
        assertTrue(jobs.started.isEmpty())
        c.confirmRestore()
        assertEquals(listOf("restore:folder:b.zip"), jobs.started)
        assertNull(s.plan)
    }

    @Test
    fun dismissingTheConfirmation_changesNothing() {
        c.requestRestore(RestoreSource.PickedFile("content://f/1"))
        c.dismissPlan()
        c.confirmRestore()
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun olderBackup_isAccepted_andFlagged() {
        access.manifest = manifest(schema = 2)
        c.requestRestore(RestoreSource.PickedFile("content://f/1"))
        assertEquals(SchemaDecision.OLDER_MIGRATES, s.plan?.schema)
    }

    @Test
    fun newerBackup_isRefused_withTheVersion() {
        access.manifest = manifest(schema = 4)
        c.requestRestore(RestoreSource.PickedFile("content://f/1"))
        assertEquals(Notice.NEWER_SCHEMA, s.notice)
        assertTrue(s.noticeDetail!!.contains("0.9"))
        assertNull(s.plan)
    }

    @Test
    fun notABackup_andUnknownFormat_areRefused() {
        access.manifest = null
        c.requestRestore(RestoreSource.PickedFile("content://f/1"))
        assertEquals(Notice.NOT_A_BACKUP, s.notice)
        access.manifest = manifest(format = 99)
        c.requestRestore(RestoreSource.PickedFile("content://f/1"))
        assertEquals(Notice.NOT_A_BACKUP, s.notice)
        assertNull(s.plan)
    }

    @Test
    fun restoreIsRefusedWhileRecording() {
        library.recording = true
        c.requestRestore(RestoreSource.InFolder("b.zip"))
        assertEquals(Notice.RECORDING, s.notice)
        assertNull(s.plan)
        // Recording started between the question and the answer.
        library.recording = false
        c.requestRestore(RestoreSource.InFolder("b.zip"))
        library.recording = true
        c.confirmRestore()
        assertEquals(Notice.RECORDING, s.notice)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun unreadableSource_isReported() {
        val failing = object : FolderAccess by access {
            override fun peekManifest(tree: String?, source: RestoreSource): BackupManifest? = throw java.io.IOException("denied")
        }
        val c2 = BackupController(store, failing, jobs, library, 3, { now })
        c2.requestRestore(RestoreSource.PickedFile("content://f/1"))
        assertEquals(Notice.READ_FAILED, c2.state.value.notice)
    }

    @Test
    fun delete_removesFromFolder_refusedWhileBusy_andReportsFailure() {
        c.delete("a.zip")
        assertEquals(listOf("a.zip"), access.deleted)
        access.deleteWorks = false
        c.delete("b.zip")
        assertEquals(Notice.DELETE_FAILED, s.notice)
        jobs.state.value = JobStatus.Running(JobKind.BACKUP, JobPhase.WRITING)
        c.onJobStatus(jobs.state.value)
        c.delete("c.zip")
        assertEquals(Notice.BUSY, s.notice)
        assertFalse("c.zip" in access.deleted)
    }

    @Test
    fun reminder_followsTheSevenDayRule_andIsQuietWithoutALibrary() {
        assertTrue(s.remind)
        store.lastBackupAt = now - 6 * day
        c.refresh()
        assertFalse(s.remind)
        store.lastBackupAt = now - 7 * day
        c.refresh()
        assertTrue(s.remind)
        store.lastBackupAt = null
        library.counts = ManifestCounts(0, 0, 0)
        c.refresh()
        assertFalse(s.remind)
    }

    @Test
    fun lastBackup_isTheNewestOfStoredDateAndFolderListing() {
        store.lastBackupAt = 50 * day
        access.listing = listOf(BackupFileInfo(BackupFormat.fileName(97 * day), 1, 1))
        c.refresh()
        assertEquals(BackupFormat.parseName(BackupFormat.fileName(97 * day)), s.lastBackupAt)
        assertFalse(s.remind)
    }

    @Test
    fun finishingAJob_refreshesTheList_andDismissingRemembersIt() {
        c.onJobStatus(JobStatus.Running(JobKind.BACKUP, JobPhase.WRITING))
        assertTrue(s.busy)
        access.listing = listOf(BackupFileInfo("ideas-backup-20250301-100000.zip", 20, 2))
        c.onJobStatus(JobStatus.Finished("job-1", JobKind.BACKUP, JobOutcome.BackupDone("ideas-backup-20250301-100000.zip", 20)))
        assertFalse(s.busy)
        assertEquals(1, s.backups.size)
        c.dismissResult()
        assertEquals("job-1", store.dismissedJobId)
        assertEquals(JobStatus.Idle, s.job)
    }

    @Test
    fun cancel_goesToTheJobsLayer() {
        c.cancelJob()
        assertEquals(1, jobs.cancelled)
    }

    @Test
    fun pickingAFolder_keepsAccess_orReportsTheError() {
        c.onFolderPicked("content://tree/2")
        assertEquals("content://tree/2", store.folder)
        access.persistError = "SecurityException: no"
        c.onFolderPicked("content://tree/3")
        assertEquals("content://tree/2", store.folder)
        assertEquals(Notice.FOLDER_ERROR, s.notice)
    }

    @Test
    fun outcomesAndSourcesSurviveEncoding() {
        listOf(
            JobOutcome.RestoreDone, JobOutcome.Cancelled, JobOutcome.Failed(BackupFailure.RENAME_FAILED),
            JobOutcome.RestoreFailed(true), JobOutcome.RestoreFailed(false), JobOutcome.Rejected(RejectReason.NEWER_SCHEMA),
        ).forEach { assertEquals(it, JobOutcome.decode(it.encode())) }
        assertEquals(JobOutcome.BackupDone("n.zip", 5), JobOutcome.decode("ok", "n.zip", 5))
        assertNull(JobOutcome.decode(null))
        assertNull(JobOutcome.decode("garbage"))
        val sources = listOf(RestoreSource.InFolder("a.zip"), RestoreSource.PickedFile("content://x/y:z"))
        sources.forEach { assertEquals(it, RestoreSource.decode(it.encode())) }
        assertNull(RestoreSource.decode("nope"))
    }
}
