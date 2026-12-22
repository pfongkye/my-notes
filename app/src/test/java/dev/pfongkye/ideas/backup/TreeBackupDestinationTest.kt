package dev.pfongkye.ideas.backup

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** An in-memory folder with switches to make the provider misbehave the way a cloud provider could. */
class FakeTree : DocumentTree {
    enum class Rename { WORKS, RETURNS_NULL, THROWS, CHANGES_NAME }

    class Doc(val id: String, var name: String, var data: ByteArray = ByteArray(0))

    val docs = mutableListOf<Doc>()
    var rename = Rename.WORKS
    var failCreate = false
    var corruptOnRename = false
    var failDelete = false
    var reportSizes = true
    var modified = 1000L
    private var next = 0

    val names get() = docs.map { it.name }.sorted()

    fun put(name: String, bytes: ByteArray = ByteArray(0)) = docs.add(Doc("d${next++}", name, bytes))

    override fun children() = docs.map { TreeEntry(it.id, it.name, if (reportSizes) it.data.size.toLong() else 0L, modified) }

    override fun create(name: String): String {
        if (failCreate) throw IOException("refused")
        return Doc("d${next++}", name).also { docs += it }.id
    }

    override fun openOutput(id: String): OutputStream {
        val doc = docs.first { it.id == id }
        return object : ByteArrayOutputStream() {
            override fun close() {
                super.close()
                doc.data = toByteArray()
            }
        }
    }

    override fun openInput(id: String): InputStream = (docs.firstOrNull { it.id == id } ?: throw FileNotFoundException()).data.inputStream()

    override fun rename(id: String, newName: String): String? {
        val doc = docs.first { it.id == id }
        return when (rename) {
            Rename.WORKS -> { doc.name = newName; if (corruptOnRename) doc.data = doc.data.copyOf(doc.data.size - 5); doc.id }
            Rename.RETURNS_NULL -> null
            Rename.THROWS -> throw UnsupportedOperationException("no rename")
            Rename.CHANGES_NAME -> { doc.name = "$newName (1)"; doc.id }
        }
    }

    override fun delete(id: String): Boolean {
        if (failDelete) return false
        return docs.removeAll { it.id == id }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TreeBackupDestinationTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var lib: Library
    private val tree = FakeTree()
    private val dest = TreeBackupDestination(tree)

    @Before
    fun setUp() {
        lib = Library(ApplicationProvider.getApplicationContext(), tmp.newFolder("app"))
        lib.fill()
    }

    private fun run(isCancelled: () -> Boolean = { false }, onProgress: (BackupProgress) -> Unit = {}) =
        BackupEngine(lib.source()).runVerified(dest, now = 1741064767000L, onProgress = onProgress, isCancelled = isCancelled)

    private fun assertFailure(expected: BackupFailure, block: () -> Unit) {
        try {
            block()
            fail("expected $expected")
        } catch (e: BackupException) {
            assertEquals(expected, e.failure)
        }
    }

    @Test
    fun success_writesPartThenRenames_andLeavesOnlyAValidBackup() {
        val result = run()
        assertEquals(listOf(result.name), tree.names)
        assertFalse(tree.names.any { it.endsWith(".part") })
        // The file in the folder is a readable backup with the manifest of the result.
        val file = tmp.newFile("copy.zip").apply { writeBytes(tree.docs.single().data) }
        assertEquals(result.manifest, BackupVerifier.verifyStructure(file))
        assertEquals(result.name, dest.list().single().name)
        assertEquals(result.zipBytes, dest.list().single().size)
    }

    @Test
    fun writesToPartName_beforeTheRename() {
        var seen: List<String> = emptyList()
        run(onProgress = { seen = tree.names })
        assertTrue("during the write only a .part exists: $seen", seen.single().endsWith(".zip.part"))
    }

    @Test
    fun renameReturnsNull_deletesThePartial_andReportsRenameFailure() {
        tree.rename = FakeTree.Rename.RETURNS_NULL
        assertFailure(BackupFailure.RENAME_FAILED) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun renameThrows_deletesThePartial_andReportsRenameFailure() {
        tree.rename = FakeTree.Rename.THROWS
        assertFailure(BackupFailure.RENAME_FAILED) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun providerKeepsADifferentName_isNotAccepted_andNothingIsLeft() {
        tree.rename = FakeTree.Rename.CHANGES_NAME
        assertFailure(BackupFailure.RENAME_FAILED) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun existingBackupWithSameName_isKept_andNewOneFails() {
        tree.put(BackupFormat.fileName(1741064767000L), byteArrayOf(1, 2, 3))
        assertFailure(BackupFailure.RENAME_FAILED) { run() }
        assertEquals(listOf(BackupFormat.fileName(1741064767000L)), tree.names)
        assertEquals(3, tree.docs.single().data.size)
    }

    @Test
    fun cancelDuringWrite_leavesNoPartAndNoBackup() {
        var files = 0
        assertTrue(
            runCatching { run(isCancelled = { files >= 2 }, onProgress = { files = it.filesDone }) }.exceptionOrNull() is BackupCancelledException,
        )
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun cancelBeforeAnyWrite_leavesNothing() {
        assertTrue(runCatching { run(isCancelled = { true }) }.exceptionOrNull() is BackupCancelledException)
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun folderRefusesToCreate_isFolderAccessFailure_andNothingIsLeft() {
        tree.failCreate = true
        assertFailure(BackupFailure.FOLDER_ACCESS) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun fileThatDoesNotVerify_isDeleted_andReported() {
        tree.corruptOnRename = true
        assertFailure(BackupFailure.VERIFY_FAILED) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun libraryChangingDuringBackup_failsAndLeavesNothing() {
        val audio = File(lib.mediaDir, "c1/audio.m4a")
        var changed = false
        assertFailure(BackupFailure.CHANGED_DURING_BACKUP) {
            run(onProgress = { if (!changed) { changed = true; audio.writeText("different and longer content") } })
        }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun cleanupPartials_removesOnlyLeftoverBackupPartials() {
        tree.put("ideas-backup-20250101-101010.zip.part", byteArrayOf(1))
        tree.put("ideas-backup-20250101-101010.zip", byteArrayOf(2))
        tree.put("holiday.zip.part", byteArrayOf(3))
        dest.cleanupPartials()
        assertEquals(listOf("holiday.zip.part", "ideas-backup-20250101-101010.zip"), tree.names)
    }

    @Test
    fun cleanupPartials_keepsRecentAndUndatedPartials_ofOtherDevices() {
        val now = 10L * TreeBackupDestination.PARTIAL_MAX_AGE_MS
        val old = "ideas-backup-20250101-101010.zip.part"
        val recent = "ideas-backup-20250102-101010.zip.part"
        val undated = "ideas-backup-20250103-101010.zip.part"
        tree.put(old, byteArrayOf(1))
        tree.put(recent, byteArrayOf(1))
        tree.put(undated, byteArrayOf(1))
        val dates = mapOf(old to now - TreeBackupDestination.PARTIAL_MAX_AGE_MS - 1, recent to now - 60_000, undated to 0L)
        val dated = object : DocumentTree by tree {
            override fun children() = tree.children().map { it.copy(lastModified = dates.getValue(it.name)) }
        }
        TreeBackupDestination(dated, clock = { now }).cleanupPartials()
        assertEquals(listOf(recent, undated), tree.names)
    }

    @Test
    fun providerThatReportsNoSize_doesNotMakeAGoodBackupFailVerification() {
        tree.reportSizes = false
        val result = run()
        assertEquals(listOf(result.name), tree.names)
    }

    @Test
    fun providerThatReportsAWrongSize_isStillRejected() {
        tree.corruptOnRename = true
        assertFailure(BackupFailure.VERIFY_FAILED) { run() }
        assertEquals(emptyList<String>(), tree.names)
    }

    @Test
    fun list_hidesPartialFiles_soTheyNeverLookLikeBackups() {
        tree.put("ideas-backup-20250101-101010.zip.part", byteArrayOf(1))
        tree.put("ideas-backup-20250102-101010.zip", byteArrayOf(2))
        assertEquals(listOf("ideas-backup-20250102-101010.zip"), dest.list().map { it.name })
    }

    @Test
    fun delete_removesTheBackup_andAbortNeverRemovesAFinishedOne() {
        tree.put("ideas-backup-20250102-101010.zip", byteArrayOf(2))
        dest.abort("ideas-backup-20250102-101010.zip")
        assertEquals(1, tree.docs.size)
        assertTrue(dest.delete("ideas-backup-20250102-101010.zip"))
        assertEquals(0, tree.docs.size)
        assertFalse(dest.delete("missing.zip"))
        assertNotNull(runCatching { dest.openInput("missing.zip") }.exceptionOrNull() as? FileNotFoundException)
    }

    @Test
    fun verifyStream_rejectsTruncatedAndForeignData() {
        val result = run()
        val bytes = tree.docs.single().data
        assertTrue(BackupVerifier.verifyStream(bytes.inputStream(), result.manifest))
        assertFalse(BackupVerifier.verifyStream(bytes.copyOf(bytes.size / 2).inputStream(), result.manifest))
        assertFalse(BackupVerifier.verifyStream("not a zip".toByteArray().inputStream(), result.manifest))
        assertFalse(BackupVerifier.verifyStream(bytes.inputStream(), result.manifest.copy(createdAt = 1)))
    }
}
