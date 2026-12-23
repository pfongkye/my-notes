package dev.pfongkye.ideas.backup

import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Consistent copy of the live Room database.
 *
 * Method: `VACUUM INTO` on a second, raw connection. It reads the database inside one read transaction, so
 * the copy is a single point in time that includes everything still in the WAL file, and writers in the app
 * are not blocked (WAL readers do not block writers). The result is one compact file with no -wal or -shm
 * companions. The user_version and the Room identity table are copied too, so Room opens the copy as is.
 *
 * Why not `wal_checkpoint(TRUNCATE)` then copy the file: a checkpoint cannot finish while a reader is open,
 * it changes the live database, and a write between the checkpoint and the end of the copy gives a torn file.
 * Why not copy db, -wal and -shm separately: the three copies are not taken at the same instant.
 * `VACUUM INTO` needs SQLite 3.27, and minSdk 34 ships 3.39 or newer.
 */
object DatabaseSnapshot {
    /** Writes the snapshot to [target], which must not exist. Returns the Room schema version (user_version). */
    fun create(source: File, target: File): Int {
        require(!target.exists()) { "snapshot target exists" }
        target.parentFile?.mkdirs()
        val db = SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.execSQL("VACUUM INTO '${target.path.replace("'", "''")}'")
        } finally {
            db.close()
        }
        return userVersion(target)
    }

    fun userVersion(file: File): Int = open(file) { it.version }

    /**
     * `PRAGMA quick_check` says "ok". The file is opened read-write: SQLite checks the FTS4 search index with a
     * write, and on a read-only connection it reports "attempt to write a readonly database" for every database
     * from version 4 on. Only snapshots and staged copies are checked here, never the live database.
     */
    fun isIntact(file: File): Boolean = try {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        try {
            db.rawQuery("PRAGMA quick_check", null).use { it.moveToFirst() && it.getString(0) == "ok" }
        } finally {
            db.close()
        }
    } catch (e: Exception) {
        false
    }

    /** Row counts of the snapshot for the manifest. A table that does not exist counts as 0. */
    fun counts(file: File): ManifestCounts = open(file) { db ->
        fun count(table: String): Int = try {
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (e: Exception) {
            0
        }
        ManifestCounts(count("capture"), count("card"), count("media"))
    }

    private fun <T> open(file: File, block: (SQLiteDatabase) -> T): T {
        val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
        return try {
            block(db)
        } finally {
            db.close()
        }
    }
}
