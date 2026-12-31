package dev.pfongkye.ideas.sync

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The SQLite triggers that capture local edits of expenses in `sync_record`. They are the one place where a write to
 * `expense` or `receipt_line` becomes "changed here, share it", so every write path (repository, bank import, undo,
 * category change) is covered without touching its caller.
 *
 * Room does not know triggers: it neither exports nor validates them. They are created by the 14 to 15 migration and
 * again, `IF NOT EXISTS`, by [callback] each time the database is opened, so a new install and a database that came
 * from a backup also have them.
 *
 * Details that matter:
 * - Every trigger only fires while `sync_guard.on = 0`. The sync engine turns it on while it applies remote data.
 *   If the guard row is missing the condition is NULL and nothing fires, so the row is also seeded by [callback].
 * - `INSERT OR REPLACE` on an existing expense id (`ExpenseDao.upsertExpense`) removes the old row without firing the
 *   delete trigger, because `recursive_triggers` is off. The insert trigger then finds the record of that id and keeps
 *   its sync id. Only an explicit `DELETE` tombstones.
 * - A foreign key cascade (deleting an expense removes its lines) does fire the `receipt_line` delete trigger. That
 *   trigger only sets `dirty_at`, never `deleted`, so it cannot revive or hide anything.
 * - Undo of a delete re-inserts the expense with its old id: the insert trigger finds the tombstone by `expense_id` and
 *   revives the same sync id with `deleted = 0`.
 */
object SyncTriggers {
    /** Current time in ms, in SQL. */
    private const val NOW_MS = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"

    /** A random version 4 UUID, in SQL (also used to backfill the existing expenses in the migration). */
    const val NEW_UUID_SQL =
        "lower(hex(randomblob(4))) || '-' || lower(hex(randomblob(2))) || '-4' || substr(lower(hex(randomblob(2))), 2) || '-' || " +
            "substr('89ab', abs(random()) % 4 + 1, 1) || substr(lower(hex(randomblob(2))), 2) || '-' || lower(hex(randomblob(6)))"

    private const val GUARD_OFF = "WHEN (SELECT `on` FROM sync_guard WHERE id = 1) = 0"

    /** Makes sure the expense has a live record and marks it changed. Shared by the insert and update triggers. */
    private const val MARK_EXPENSE =
        "UPDATE sync_record SET deleted = 0, deleted_at = NULL, merged_into = NULL, dirty_at = $NOW_MS WHERE expense_id = NEW.id; " +
            "INSERT INTO sync_record (sync_id, expense_id, hlc, deleted, deleted_at, merged_into, seq, from_peer, dirty_at, held) " +
            "SELECT $NEW_UUID_SQL, NEW.id, '', 0, NULL, NULL, 0, NULL, $NOW_MS, 0 " +
            "WHERE NOT EXISTS (SELECT 1 FROM sync_record WHERE expense_id = NEW.id);"

    private fun markLine(expenseId: String) =
        "UPDATE sync_record SET dirty_at = $NOW_MS WHERE expense_id = $expenseId;"

    /** Every statement, each `CREATE TRIGGER IF NOT EXISTS`. */
    val STATEMENTS: List<String> = listOf(
        "CREATE TRIGGER IF NOT EXISTS sync_expense_insert AFTER INSERT ON expense $GUARD_OFF BEGIN $MARK_EXPENSE END",
        "CREATE TRIGGER IF NOT EXISTS sync_expense_update AFTER UPDATE ON expense $GUARD_OFF BEGIN $MARK_EXPENSE END",
        "CREATE TRIGGER IF NOT EXISTS sync_expense_delete AFTER DELETE ON expense $GUARD_OFF BEGIN " +
            "UPDATE sync_record SET deleted = 1, deleted_at = $NOW_MS, dirty_at = $NOW_MS WHERE expense_id = OLD.id; END",
        "CREATE TRIGGER IF NOT EXISTS sync_line_insert AFTER INSERT ON receipt_line $GUARD_OFF BEGIN ${markLine("NEW.expense_id")} END",
        "CREATE TRIGGER IF NOT EXISTS sync_line_update AFTER UPDATE ON receipt_line $GUARD_OFF BEGIN ${markLine("NEW.expense_id")} END",
        "CREATE TRIGGER IF NOT EXISTS sync_line_delete AFTER DELETE ON receipt_line $GUARD_OFF BEGIN ${markLine("OLD.expense_id")} END",
    )

    /** Creates the triggers that do not exist yet. Safe to call on every open. */
    fun install(db: SupportSQLiteDatabase) {
        for (sql in STATEMENTS) db.execSQL(sql)
    }

    /**
     * The singleton rows the sync code relies on. `INSERT OR IGNORE`, so an existing epoch or guard is kept. The
     * device id is empty until the first `SyncLog.capture`, which then starts a fresh epoch for it.
     */
    fun seed(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT OR IGNORE INTO sync_guard (id, `on`) VALUES (1, 0)")
        db.execSQL(
            "INSERT OR IGNORE INTO sync_meta (id, epoch, device_id, seq, hlc_wall, hlc_counter) VALUES (1, $NEW_UUID_SQL, '', 0, 0, 0)",
        )
    }

    /** Installs the triggers on every open (also right after create and after a restore). */
    val callback: androidx.room.RoomDatabase.Callback = object : androidx.room.RoomDatabase.Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            seed(db)
            install(db)
        }

        override fun onOpen(db: SupportSQLiteDatabase) {
            if (db.isReadOnly) return
            seed(db)
            install(db)
        }
    }
}
