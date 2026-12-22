package dev.pfongkye.ideas.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    /** Delegates to the real file access and throws [java.nio.file.AccessDeniedException] where [denied] says so. */
    private class DenyingFs(private val denied: (op: String, f: File) -> Boolean) : RecoveryFs {
        private val real = NioRecoveryFs
        private fun check(op: String, f: File) {
            if (denied(op, f)) throw java.nio.file.AccessDeniedException(f.path)
        }
        override fun exists(f: File): Boolean { check("exists", f); return real.exists(f) }
        override fun readLines(f: File): List<String> { check("readLines", f); return real.readLines(f) }
        override fun move(from: File, to: File) { check("move", from); real.move(from, to) }
        override fun deleteRecursively(f: File) { check("deleteRecursively", f); real.deleteRecursively(f) }
        override fun delete(f: File) { check("delete", f); real.delete(f) }
        override fun listNames(dir: File): List<String> { check("listNames", dir); return real.listNames(dir) }
        override fun sizeOf(dir: File): Long { check("sizeOf", dir); return real.sizeOf(dir) }
    }

    private fun recoverWith(fs: RecoveryFs) = RestoreRecovery.recoverSafely(work, 42, fs) { logs += it }

    private fun inside(dir: File, f: File) = f.path.startsWith(dir.path + File.separator)

    private fun markedSwap(): File {
        val safety = safetyFile()
        live.writeText("new library")
        marker().writeText("${live.path}\t${safety.path}\n")
        return safety
    }

    @Test
    fun unreadableDirectory_failsWithoutThrowing_andKeepsMarkerAndSafetyCopy() {
        val safety = markedSwap()
        // What an unreadable, non-searchable safety folder does: every access inside it fails.
        val dir = safety.parentFile!!
        val fs = DenyingFs { _, f -> inside(dir, f) }

        val outcome = recoverWith(fs)

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertEquals(File(work, "safety").path, outcome.safetyPath)
        assertTrue(marker().exists())
        assertEquals("new library", live.readText())
        assertEquals("old library", safety.readText())
        RestoreRecovery.deleteSafetyCopies(work, fs)
        assertTrue(safety.exists())
    }

    @Test
    fun accessErrorOnMarker_failsAndLeavesMarkerInPlace() {
        val safety = markedSwap()
        val fs = DenyingFs { op, f -> f == marker() && op == "readLines" }

        val outcome = recoverWith(fs)

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertTrue(marker().exists())
        assertTrue(brokenMarkers().isEmpty())
        assertEquals("new library", live.readText())
        assertEquals("old library", safety.readText())
    }

    @Test
    fun accessErrorWhenCheckingMarkerExists_isNotNothingToDo() {
        val safety = markedSwap()
        val outcome = recoverWith(DenyingFs { op, f -> f == marker() && op == "exists" })

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertTrue(marker().exists())
        assertEquals("old library", safety.readText())
        // The cleanup at start cannot tell either, so it keeps the copy.
        RestoreRecovery.deleteSafetyCopies(work, DenyingFs { op, f -> f == marker() && op == "exists" })
        assertTrue(safety.exists())
    }

    @Test
    fun accessErrorMovingSafetyCopyBack_keepsMarkerAndSafetyCopy() {
        val safety = markedSwap()
        val outcome = recoverWith(DenyingFs { op, f -> op == "move" && f == safety })

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertTrue(marker().exists())
        assertEquals("old library", safety.readText())
        assertEquals(safety.length(), outcome.safetySizeBytes)
        RestoreRecovery.deleteSafetyCopies(work)
        assertTrue(safety.exists())
        // The next start, with access back, repairs it.
        assertEquals(RecoveryStatus.ROLLED_BACK, recover().status)
        assertEquals("old library", live.readText())
    }

    @Test
    fun accessErrorListingSafetyDirectory_failsWithoutThrowing() {
        val safety = markedSwap()
        val safetyRoot = File(work, "safety")
        val fs = DenyingFs { op, f -> f == safetyRoot && (op == "listNames" || op == "sizeOf") }

        val outcome = recoverWith(fs)

        // Moving the item back does not list the folder, so this repairs; the access errors only matter for the size.
        assertTrue(outcome.status == RecoveryStatus.ROLLED_BACK)
        assertEquals("old library", live.readText())
        assertFalse(marker().exists())
        // With the marker gone, the cleanup cannot list the work folder for broken markers: it keeps the copy.
        File(work, "safety/2/0-x").apply { parentFile!!.mkdirs(); writeText("y") }
        RestoreRecovery.deleteSafetyCopies(work, DenyingFs { op, f -> op == "listNames" && f == work })
        assertTrue(File(work, "safety/2/0-x").exists())
        assertFalse(safety.exists())
    }

    @Test
    fun accessErrorListingSafetyDirectoryAfterFailure_stillReportsPathWithUnknownSize() {
        val safety = markedSwap()
        val safetyRoot = File(work, "safety")
        val fs = DenyingFs { op, f -> (op == "move" && f == safety) || (f == safetyRoot && op == "sizeOf") }

        val outcome = recoverWith(fs)

        assertEquals(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, outcome.status)
        assertEquals(safetyRoot.path, outcome.safetyPath)
        assertEquals(0L, outcome.safetySizeBytes)
        assertTrue(marker().exists())
        assertEquals("old library", safety.readText())
    }

    @Test
    fun absentSafetyCopy_isOk_andIsNotAnError() {
        // NoSuchFile, not an access error: the swap had not reached this item, nothing to put back.
        live.writeText("current")
        marker().writeText("${live.path}\t${File(work, "safety/9/0-ideas.db").path}\n")

        val outcome = recoverWith(DenyingFs { _, _ -> false })

        assertEquals(RecoveryStatus.OK, outcome.status)
        assertEquals("current", live.readText())
        assertFalse(marker().exists())
        assertNull(outcome.safetyPath)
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
