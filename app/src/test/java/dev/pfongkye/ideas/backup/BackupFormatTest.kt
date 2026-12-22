package dev.pfongkye.ideas.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class BackupFormatTest {
    private val utc: ZoneId = ZoneOffset.UTC

    @Test
    fun fileName_usesTimestampInGivenZone() {
        // 2025-03-04 05:06:07 UTC
        val t = 1741064767000L
        assertEquals("ideas-backup-20250304-050607.zip", BackupFormat.fileName(t, utc))
        assertEquals("ideas-backup-20250304-060607.zip", BackupFormat.fileName(t, ZoneId.of("Europe/Paris")))
    }

    @Test
    fun parseName_roundTrips_andRejectsOthers() {
        val t = 1741064767000L
        assertEquals(t, BackupFormat.parseName(BackupFormat.fileName(t, utc), utc))
        assertNull(BackupFormat.parseName("ideas-backup-test.txt", utc))
        assertNull(BackupFormat.parseName("ideas-backup-20250304-050607.zip.part", utc))
        assertNull(BackupFormat.parseName("ideas-backup-20251304-050607.zip", utc))
        assertNull(BackupFormat.parseName("photo.zip", utc))
    }

    @Test
    fun sortBackups_newestFirst_andDropsForeignFiles() {
        val files = listOf(
            BackupFileInfo("ideas-backup-20250101-000000.zip", 1, 5),
            BackupFileInfo("notes.txt", 1, 99),
            BackupFileInfo("ideas-backup-20250301-000000.zip", 1, 1),
            BackupFileInfo("ideas-backup-20250201-120000.zip", 1, 3),
            BackupFileInfo("ideas-backup-20250301-000000.zip.part", 1, 100),
        )
        assertEquals(
            listOf("ideas-backup-20250301-000000.zip", "ideas-backup-20250201-120000.zip", "ideas-backup-20250101-000000.zip"),
            BackupFormat.sortBackups(files, utc).map { it.name },
        )
    }

    @Test
    fun reminderRule_sevenDays() {
        val day = 24 * 60 * 60 * 1000L
        val now = 100 * day
        assertTrue(BackupFormat.shouldRemind(now, null, hasLibrary = true))
        assertFalse(BackupFormat.shouldRemind(now, null, hasLibrary = false))
        assertFalse(BackupFormat.shouldRemind(now, now - 6 * day, true))
        assertTrue(BackupFormat.shouldRemind(now, now - 7 * day, true))
        assertTrue(BackupFormat.shouldRemind(now, now - 30 * day, true))
        assertFalse(BackupFormat.shouldRemind(now, now - 30 * day, false))
    }

    @Test
    fun bytesInFrench() {
        val s = "\u00A0"
        assertEquals("0${s}octets", BackupFormat.formatBytesFr(0))
        assertEquals("1${s}octet", BackupFormat.formatBytesFr(1))
        assertEquals("1023${s}octets", BackupFormat.formatBytesFr(1023))
        assertEquals("1,0${s}Ko", BackupFormat.formatBytesFr(1024))
        assertEquals("1,5${s}Ko", BackupFormat.formatBytesFr(1536))
        assertEquals("20,0${s}Mo", BackupFormat.formatBytesFr(20L * 1024 * 1024))
        assertEquals("1,5${s}Go", BackupFormat.formatBytesFr(1536L * 1024 * 1024))
        assertEquals("0${s}octets", BackupFormat.formatBytesFr(-5))
    }
}
