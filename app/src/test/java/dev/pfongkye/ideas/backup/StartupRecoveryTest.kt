package dev.pfongkye.ideas.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Startup recovery must never throw and must never delete the safety copy when it fails. */
class StartupRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var work: File
    private lateinit var live: File
    private val logs = mutableListOf<String>()

    @Before
    fun setUp() {
        work = tmp.newFolder("work")
        live = File(tmp.newFolder("data"), "ideas.db")
    }

    private fun recover(now: Long = 42) = RestoreRecovery.recoverSafely(work, now) { logs += it }

    private fun safetyFile(): File = File(work, "safety/1/0-ideas.db").apply { parentFile!!.mkdirs(); writeText("old library") }

    private fun marker() = File(work, "swap-in-progress")

    private fun brokenMarkers() = work.listFiles()!!.filter { it.name.startsWith("restore.marker.broken-") }

    private fun assertKept(outcome: RecoveryOutcome, safety: File) {
        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertTrue(safety.exists())
        assertEquals("old library", safety.readText())
        assertEquals(File(work, "safety").path, outcome.safetyPath)
        assertEquals(safety.length(), outcome.safetySizeBytes)
        // The cleanup at start must not delete it either.
        RestoreRecovery.deleteSafetyCopies(work)
        assertTrue(safety.exists())
    }

    @Test
    fun noMarker_isNothingToDo() {
        assertEquals(RecoveryStatus.NOTHING_TO_DO, recover().status)
    }

    @Test
    fun corruptMarker_isMovedAside_andSafetyCopyAndNewFilesStay() {
        val safety = safetyFile()
        live.writeText("new library")
        marker().writeBytes(byteArrayOf(0, -1, -2, 7, 9, 10, 99))

        val outcome = recover()

        assertKept(outcome, safety)
        assertEquals("new library", live.readText())
        assertFalse(marker().exists())
        assertEquals(1, brokenMarkers().size)
        assertEquals("restore.marker.broken-42", brokenMarkers().single().name)
        // The next start has no marker, so it does not loop, and still keeps the safety copy.
        assertEquals(RecoveryStatus.NOTHING_TO_DO, recover().status)
        RestoreRecovery.deleteSafetyCopies(work)
        assertTrue(safety.exists())
        assertTrue(logs.isNotEmpty())
    }

    @Test
    fun markerWithOneColumn_isCorrupt() {
        val safety = safetyFile()
        marker().writeText("${live.path}\n")
        assertKept(recover(), safety)
        assertEquals(1, brokenMarkers().size)
    }

    @Test
    fun markerPointingOutsideSafety_isCorrupt_andLiveFileIsNotTouched() {
        val safety = safetyFile()
        live.writeText("new library")
        val other = File(tmp.root, "elsewhere.txt").apply { writeText("x") }
        marker().writeText("${live.path}\t${other.path}\n")
        assertKept(recover(), safety)
        assertEquals("new library", live.readText())
        assertEquals("x", other.readText())
    }

    @Test
    fun truncatedMarkerLine_isCorrupt() {
        val safety = safetyFile()
        // The process died while the marker was written: the line stops inside the safety path.
        marker().writeText("${live.path}\t${work.path}/saf")
        assertKept(recover(), safety)
    }

    @Test
    fun emptyMarker_isHarmless_andIsCleared() {
        marker().writeText("")
        assertEquals(RecoveryStatus.OK, recover().status)
        assertFalse(marker().exists())
        assertTrue(brokenMarkers().isEmpty())
    }

    @Test
    fun markerPointingAtMissingFolder_isOk() {
        live.writeText("current")
        marker().writeText("${live.path}\t${File(work, "safety/9/0-ideas.db").path}\n")
        assertEquals(RecoveryStatus.OK, recover().status)
        assertEquals("current", live.readText())
        assertFalse(marker().exists())
    }

    @Test
    fun unreadableMarker_aDirectory_isMovedAside() {
        val safety = safetyFile()
        marker().mkdirs()
        File(marker(), "x").writeText("x")
        assertKept(recover(), safety)
        assertEquals(1, brokenMarkers().size)
    }

    @Test
    fun truncatedFileInSafetyFolder_isPutBack_asIs() {
        val safety = safetyFile()
        safety.writeText("trunc")
        live.writeText("new library")
        marker().writeText("${live.path}\t${safety.path}\n")

        val outcome = recover()

        assertEquals(RecoveryStatus.ROLLED_BACK, outcome.status)
        assertEquals("trunc", live.readText())
        assertFalse(marker().exists())
    }

    @Test
    fun unreadableDirectory_failsWithoutThrowing_andKeepsMarkerAndSafetyCopy() {
        val safety = safetyFile()
        live.writeText("new library")
        marker().writeText("${live.path}\t${safety.path}\n")
        val dir = safety.parentFile!!
        dir.setReadable(false); dir.setExecutable(false); dir.setWritable(false)
        try {
            // Running as root ignores permissions: nothing to check then.
            assumeTrue(!dir.canRead() || !File(dir, safety.name).exists())
            val outcome = recover()
            assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
            assertTrue(marker().exists())
        } finally {
            dir.setReadable(true); dir.setExecutable(true); dir.setWritable(true)
        }
        assertEquals("old library", safety.readText())
    }

    @Test
    fun moveFailure_keepsMarker_andRetryWorks() {
        val safety = safetyFile()
        // A live path whose parent is a file: the move cannot succeed.
        val blocked = File(tmp.newFile("blocker"), "ideas.db")
        marker().writeText("${blocked.path}\t${safety.path}\n")

        val outcome = recover()

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertTrue(marker().exists())
        assertTrue(safety.exists())
        RestoreRecovery.deleteSafetyCopies(work)
        assertTrue("kept while the marker exists", safety.exists())
        assertNotNull(outcome.safetyPath)
    }

    @Test
    fun rollback_putsOldLibraryBack() {
        val safety = safetyFile()
        live.writeText("half installed")
        marker().writeText("${live.path}\t${safety.path}\n")

        val outcome = recover()

        assertEquals(RecoveryStatus.ROLLED_BACK, outcome.status)
        assertEquals("old library", live.readText())
        assertFalse(marker().exists())
        RestoreRecovery.deleteSafetyCopies(work)
        assertFalse(File(work, "safety").exists())
    }

    @Test
    fun successPath_noMarker_safetyCopyIsDropped() {
        safetyFile()
        assertEquals(RecoveryStatus.NOTHING_TO_DO, recover().status)
        RestoreRecovery.deleteSafetyCopies(work)
        assertFalse(File(work, "safety").exists())
    }

    @Test
    fun missingWorkDir_isNothingToDo() {
        assertEquals(RecoveryStatus.NOTHING_TO_DO, RestoreRecovery.recoverSafely(File(tmp.root, "nope"), 1) {}.status)
    }
}
