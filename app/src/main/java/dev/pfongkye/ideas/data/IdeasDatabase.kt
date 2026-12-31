package dev.pfongkye.ideas.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.pfongkye.ideas.expenses.ProductNormaliser
import dev.pfongkye.ideas.sync.SyncTriggers

@Database(
    entities = [
        CaptureEntity::class,
        MediaEntity::class,
        ExtractionEntity::class,
        CardEntity::class,
        CardCaptureEntity::class,
        TagEntity::class,
        CardTagEntity::class,
        QuestionEntity::class,
        CardTaskEntity::class,
        SearchIndexEntity::class,
        EmbeddingEntity::class,
        LinkEntity::class,
        ExpenseCategoryEntity::class,
        ExpenseEntity::class,
        BudgetEntity::class,
        BudgetAlertStateEntity::class,
        PurchasedItemEntity::class,
        PendingReceiptEntity::class,
        ImportedReceiptHashEntity::class,
        ExpenseReceiptInfoEntity::class,
        ReceiptLinkRejectionEntity::class,
        ReceiptLineEntity::class,
        PendingReceiptLineEntity::class,
        ProductEntity::class,
        ProductAliasEntity::class,
        BankTransactionEntity::class,
        MerchantCategoryEntity::class,
        ExpenseEmbeddingEntity::class,
        SyncRecordEntity::class,
        SyncHeldEntity::class,
        SyncPeerEntity::class,
        SyncMetaEntity::class,
        SyncGuardEntity::class,
    ],
    version = IdeasDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 6, to = 7)],
)
@TypeConverters(Converters::class)
abstract class IdeasDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao

    abstract fun cardDao(): CardDao

    abstract fun searchDao(): SearchDao

    abstract fun embeddingDao(): EmbeddingDao

    abstract fun linkDao(): LinkDao

    abstract fun expenseDao(): ExpenseDao

    abstract fun bankDao(): BankDao

    abstract fun syncDao(): SyncDao

    abstract fun expenseEmbeddingDao(): ExpenseEmbeddingDao

    abstract fun expenseSearchDao(): dev.pfongkye.ideas.expenses.search.ExpenseSearchDao

    companion object {
        /** Schema version. A backup made by a newer version is refused, an older one is migrated. */
        const val VERSION = 16

        /**
         * Adds the search index and fills it for the cards already stored. Written by hand: an
         * auto-migration cannot fill a table, and the indexed text is made in Kotlin.
         */
        val MIGRATION_3_4: Migration = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SearchIndexSql.CREATE_TABLE)
                SearchIndexSql.rebuild(db)
            }
        }

        /**
         * Adds the vectors and the links between cards. Written by hand so the SQL is reviewable and nothing can drop
         * data: it only creates tables and indices (the same statements as `schemas/.../5.json`). No card is touched; the
         * vectors are made in the background once the user has chosen an embedding model.
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `embedding` (`card_id` TEXT NOT NULL, `model_id` TEXT NOT NULL, `dim` INTEGER NOT NULL, " +
                        "`vector` BLOB NOT NULL, `text_hash` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`card_id`), " +
                        "FOREIGN KEY(`card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_embedding_model_id` ON `embedding` (`model_id`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `link` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `from_card_id` TEXT NOT NULL, " +
                        "`to_card_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "FOREIGN KEY(`from_card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_link_from_card_id` ON `link` (`from_card_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_link_to_card_id` ON `link` (`to_card_id`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_link_from_card_id_to_card_id_kind` ON `link` (`from_card_id`, `to_card_id`, `kind`)",
                )
            }
        }

        /**
         * Adds the expenses module: categories, expenses, budgets, the alert state of each budget and the items bought
         * before (the same statements as `schemas/.../6.json`). It only creates tables and indices. The default
         * categories are added in Kotlin the first time the module is used, so nothing is seeded here.
         */
        val MIGRATION_5_6: Migration = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense_category` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `icon_key` TEXT NOT NULL, `color` INTEGER NOT NULL, `sort` INTEGER NOT NULL, `builtin` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `category_id` INTEGER, `title` TEXT NOT NULL, `note` TEXT NOT NULL, `date_day` INTEGER NOT NULL, `source` TEXT NOT NULL, `receipt_path` TEXT, `barcode` TEXT, `quantity` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, FOREIGN KEY(`category_id`) REFERENCES `expense_category`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_date_day` ON `expense` (`date_day`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_category_id` ON `expense` (`category_id`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `budget` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category_id` INTEGER, `month` TEXT, `limit_minor` INTEGER NOT NULL, `warn_percent` INTEGER NOT NULL DEFAULT 80, FOREIGN KEY(`category_id`) REFERENCES `expense_category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_budget_category_id` ON `budget` (`category_id`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `budget_alert_state` (`budget_id` INTEGER NOT NULL, `month` TEXT NOT NULL, `level` INTEGER NOT NULL, PRIMARY KEY(`budget_id`, `month`), FOREIGN KEY(`budget_id`) REFERENCES `budget`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `purchased_item` (`key` TEXT NOT NULL, `name` TEXT NOT NULL, `last_unit_price` INTEGER NOT NULL, `category_id` INTEGER, `times_bought` INTEGER NOT NULL, `last_bought_at` INTEGER NOT NULL, `barcode` TEXT, PRIMARY KEY(`key`), FOREIGN KEY(`category_id`) REFERENCES `expense_category`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_purchased_item_category_id` ON `purchased_item` (`category_id`)")
            }
        }

        /**
         * Makes expense categories editable. Adds `key` (the default category a row comes from) and `archived`. The
         * default rows get their name as key. "Water" is no longer a default: it is archived but stays a default row, so
         * the expenses that use it keep showing "Water" or "Eau". No expense, item or budget is changed.
         */
        val MIGRATION_7_8: Migration = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expense_category` ADD COLUMN `key` TEXT")
                db.execSQL("ALTER TABLE `expense_category` ADD COLUMN `archived` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE `expense_category` SET `key` = `name` WHERE `builtin` = 1")
                db.execSQL("UPDATE `expense_category` SET `archived` = 1 WHERE `builtin` = 1 AND `name` = 'Water'")
                db.execSQL("DELETE FROM `budget` WHERE `category_id` IN (SELECT `id` FROM `expense_category` WHERE `archived` = 1)")
            }
        }

        /**
         * Adds the product lines of a receipt, one table for saved expenses and one for drafts that wait for the user (the
         * same statements as `schemas/.../9.json`). It only creates tables and indices, no existing row is touched.
         */
        val MIGRATION_8_9: Migration = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `receipt_line` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `expense_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `quantity_milli` INTEGER NOT NULL, `unit` TEXT, `unit_price_minor` INTEGER NOT NULL, `total_minor` INTEGER NOT NULL, `discount_minor` INTEGER NOT NULL DEFAULT 0, `discount_percent` INTEGER, FOREIGN KEY(`expense_id`) REFERENCES `expense`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_receipt_line_expense_id` ON `receipt_line` (`expense_id`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `pending_receipt_line` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `pending_id` TEXT NOT NULL, `position` INTEGER NOT NULL, `name` TEXT NOT NULL, `quantity_milli` INTEGER NOT NULL, `unit` TEXT, `unit_price_minor` INTEGER NOT NULL, `total_minor` INTEGER NOT NULL, `discount_minor` INTEGER NOT NULL DEFAULT 0, `discount_percent` INTEGER, FOREIGN KEY(`pending_id`) REFERENCES `pending_receipt`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_pending_receipt_line_pending_id` ON `pending_receipt_line` (`pending_id`)")
            }
        }

        /**
         * Adds the product inventory: the `product` and `product_alias` tables and `receipt_line.product_id` (the same
         * structure as `schemas/.../10.json`). The lines already stored are backfilled in Kotlin with the same
         * [ProductNormaliser] the app uses later, so a product made here is the one a new receipt finds: one product per
         * distinct key, named after the first line (lowest id) that has it. No line, expense or category is changed apart
         * from the new column.
         */
        val MIGRATION_9_10: Migration = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `product` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `display_name` TEXT NOT NULL, `normalised_key` TEXT NOT NULL, `category_id` INTEGER, `barcode` TEXT, `created_at` INTEGER NOT NULL, FOREIGN KEY(`category_id`) REFERENCES `expense_category`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_product_normalised_key` ON `product` (`normalised_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_product_category_id` ON `product` (`category_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_product_barcode` ON `product` (`barcode`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `product_alias` (`alias_key` TEXT NOT NULL, `product_id` INTEGER NOT NULL, PRIMARY KEY(`alias_key`), FOREIGN KEY(`product_id`) REFERENCES `product`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_product_alias_product_id` ON `product_alias` (`product_id`)")
                db.execSQL("ALTER TABLE `receipt_line` ADD COLUMN `product_id` INTEGER REFERENCES `product`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_receipt_line_product_id` ON `receipt_line` (`product_id`)")
                backfillProducts(db)
            }
        }

        private fun backfillProducts(db: SupportSQLiteDatabase) {
            val lines = mutableListOf<Pair<Long, String>>()
            db.query("SELECT `id`, `name` FROM `receipt_line` ORDER BY `id`").use {
                while (it.moveToNext()) lines += it.getLong(0) to it.getString(1)
            }
            val ids = HashMap<String, Long>()
            val now = System.currentTimeMillis()
            for ((lineId, name) in lines) {
                val key = ProductNormaliser.key(name)
                if (key.isEmpty()) continue
                val productId = ids.getOrPut(key) {
                    db.execSQL("INSERT INTO `product` (`display_name`, `normalised_key`, `created_at`) VALUES (?, ?, ?)", arrayOf<Any>(name.trim(), key, now))
                    val id = db.query("SELECT last_insert_rowid()").use { c -> c.moveToFirst(); c.getLong(0) }
                    db.execSQL("INSERT INTO `product_alias` (`alias_key`, `product_id`) VALUES (?, ?)", arrayOf<Any>(key, id))
                    id
                }
                db.execSQL("UPDATE `receipt_line` SET `product_id` = ? WHERE `id` = ?", arrayOf<Any>(productId, lineId))
            }
        }

        /**
         * Adds the card kind, the event dates, the kind a capture was asked for, and the checklist table (the same
         * statements as `schemas/.../11.json`). Every existing card becomes an IDEA, nothing is dropped or rewritten.
         */
        val MIGRATION_10_11: Migration = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `card` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'IDEA'")
                db.execSQL("ALTER TABLE `card` ADD COLUMN `eventStartAt` INTEGER")
                db.execSQL("ALTER TABLE `card` ADD COLUMN `eventEndAt` INTEGER")
                db.execSQL("ALTER TABLE `card` ADD COLUMN `eventAllDay` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `capture` ADD COLUMN `requestedKind` TEXT NOT NULL DEFAULT 'IDEA'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `card_task` (`id` TEXT NOT NULL, `cardId` TEXT NOT NULL, `text` TEXT NOT NULL, `done` INTEGER NOT NULL, `dueAt` INTEGER, `dueHasTime` INTEGER NOT NULL DEFAULT 0, `position` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`cardId`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_task_cardId` ON `card_task` (`cardId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_card_task_dueAt` ON `card_task` (`dueAt`)")
            }
        }

        /**
         * Adds the bank movements table (the same statements as `schemas/.../12.json`). It only creates a table and its
         * indices, no existing row is touched.
         */
        val MIGRATION_11_12: Migration = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `bank_transaction` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account_ref` TEXT NOT NULL, `ext_key` TEXT, `fingerprint` TEXT NOT NULL, `status` TEXT NOT NULL, `state` TEXT NOT NULL, `amount_minor` INTEGER NOT NULL, `currency` TEXT NOT NULL, `date_day` INTEGER NOT NULL, `label` TEXT NOT NULL, `expense_id` INTEGER, `match_expense_id` INTEGER, `created_at` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, FOREIGN KEY(`expense_id`) REFERENCES `expense`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL , FOREIGN KEY(`match_expense_id`) REFERENCES `expense`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_bank_transaction_account_ref_ext_key` ON `bank_transaction` (`account_ref`, `ext_key`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transaction_account_ref_fingerprint` ON `bank_transaction` (`account_ref`, `fingerprint`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transaction_state` ON `bank_transaction` (`state`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transaction_expense_id` ON `bank_transaction` (`expense_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bank_transaction_match_expense_id` ON `bank_transaction` (`match_expense_id`)")
            }
        }

        /**
         * Adds the merchant to category memory (the same statements as `schemas/.../13.json`). It only creates a table
         * and its index, no existing row is touched.
         */
        val MIGRATION_12_13: Migration = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `merchant_category` (`merchant_key` TEXT NOT NULL, `category_id` INTEGER NOT NULL, `kept` INTEGER NOT NULL DEFAULT 0, `updated` INTEGER NOT NULL, PRIMARY KEY(`merchant_key`), FOREIGN KEY(`category_id`) REFERENCES `expense_category`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_merchant_category_category_id` ON `merchant_category` (`category_id`)")
            }
        }

        /**
         * Adds the expense embeddings table (the same statements as `schemas/.../14.json`). It only creates a table and
         * its index: the vectors are derived data and the embedding job fills them when search by meaning is on.
         */
        val MIGRATION_13_14: Migration = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense_embedding` (`kind` TEXT NOT NULL, `ref_id` INTEGER NOT NULL, `model_id` TEXT NOT NULL, `dim` INTEGER NOT NULL, `vector` BLOB NOT NULL, `text_hash` TEXT NOT NULL, `updated_at` INTEGER NOT NULL, PRIMARY KEY(`kind`, `ref_id`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_embedding_model_id` ON `expense_embedding` (`model_id`)")
            }
        }

                /**
         * Adds the household sync tables (the same statements as `schemas/.../15.json`), gives every existing expense a
         * sync id and creates the triggers. The backfill is plain SQL: one `sync_record` per expense with a random UUID,
         * an empty clock and `dirty_at = created_at`, so the first sync stamps and shares them in the order they were
         * made. No expense row is touched. `sync_meta` and `sync_guard` get their single row (guard off); the device id of
         * the meta row is empty until the first `SyncLog.capture`.
         */
        val MIGRATION_14_15: Migration = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_record` (`sync_id` TEXT NOT NULL, `expense_id` INTEGER, `hlc` TEXT NOT NULL, `deleted` INTEGER NOT NULL DEFAULT 0, `deleted_at` INTEGER, `merged_into` TEXT, `seq` INTEGER NOT NULL DEFAULT 0, `from_peer` TEXT, `dirty_at` INTEGER, `held` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`sync_id`))",
                )
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_record_expense_id` ON `sync_record` (`expense_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_record_seq` ON `sync_record` (`seq`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sync_record_dirty_at` ON `sync_record` (`dirty_at`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_held` (`sync_id` TEXT NOT NULL, `matches_sync_id` TEXT NOT NULL, `payload` TEXT NOT NULL, `received_at` INTEGER NOT NULL, PRIMARY KEY(`sync_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_peer` (`device_id` TEXT NOT NULL, `epoch` TEXT NOT NULL, `name` TEXT NOT NULL, `last_seen` INTEGER NOT NULL, `last_sync` INTEGER NOT NULL, `pulled_seq` INTEGER NOT NULL, `reset_seq` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`device_id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sync_meta` (`id` INTEGER NOT NULL, `epoch` TEXT NOT NULL, `device_id` TEXT NOT NULL, `seq` INTEGER NOT NULL, `hlc_wall` INTEGER NOT NULL, `hlc_counter` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                )
                db.execSQL("CREATE TABLE IF NOT EXISTS `sync_guard` (`id` INTEGER NOT NULL, `on` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                SyncTriggers.seed(db)
                db.execSQL(
                    "INSERT INTO sync_record (sync_id, expense_id, hlc, deleted, deleted_at, merged_into, seq, from_peer, dirty_at, held) " +
                        "SELECT ${SyncTriggers.NEW_UUID_SQL}, id, '', 0, NULL, NULL, 0, NULL, created_at, 0 FROM expense ORDER BY id",
                )
                SyncTriggers.install(db)
            }
        }

        /**
         * Receipt import and linking (one migration for the whole feature, unreleased). Part 1 and 2: the hash of the
         * imported receipt file on the pending draft, and the table that remembers every imported hash. Part 3: the shop block
         * and payment columns of the pending draft, and the table `expense_receipt_info` that keeps them with the expense.
         * Only adds nullable columns and tables, so no row is touched (the same statements as `schemas/.../16.json`).
         */
        val MIGRATION_15_16: Migration = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `pending_receipt` ADD COLUMN `content_hash` TEXT")
                for (column in listOf("store_name", "store_address", "store_postcode", "store_town")) {
                    db.execSQL("ALTER TABLE `pending_receipt` ADD COLUMN `$column` TEXT")
                }
                db.execSQL("ALTER TABLE `pending_receipt` ADD COLUMN `receipt_minute` INTEGER")
                for (column in listOf("receipt_total_minor", "pay_card_minor", "pay_voucher_minor", "pay_cash_minor", "pay_other_minor", "discount_minor")) {
                    db.execSQL("ALTER TABLE `pending_receipt` ADD COLUMN `$column` INTEGER")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `expense_receipt_info` (`expense_id` INTEGER NOT NULL, `content_hash` TEXT, `store_name` TEXT, `store_address` TEXT, `store_postcode` TEXT, `store_town` TEXT, `receipt_day` INTEGER, `receipt_minute` INTEGER, `receipt_total_minor` INTEGER, `pay_card_minor` INTEGER, `pay_voucher_minor` INTEGER, `pay_cash_minor` INTEGER, `pay_other_minor` INTEGER, `discount_minor` INTEGER, `bank_tx_id` INTEGER, `linked_at` INTEGER, PRIMARY KEY(`expense_id`), FOREIGN KEY(`expense_id`) REFERENCES `expense`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`bank_tx_id`) REFERENCES `bank_transaction`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_receipt_info_content_hash` ON `expense_receipt_info` (`content_hash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_expense_receipt_info_bank_tx_id` ON `expense_receipt_info` (`bank_tx_id`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `imported_receipt_hash` (`hash` TEXT NOT NULL, `imported_at` INTEGER NOT NULL, PRIMARY KEY(`hash`))")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `receipt_link_rejection` (`receipt_key` TEXT NOT NULL, `bank_tx_id` INTEGER NOT NULL, PRIMARY KEY(`receipt_key`, `bank_tx_id`), FOREIGN KEY(`bank_tx_id`) REFERENCES `bank_transaction`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_receipt_link_rejection_bank_tx_id` ON `receipt_link_rejection` (`bank_tx_id`)")
            }
        }

        /** Every migration that is not automatic. Register all of them wherever Room builds the database. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16)
    }
}

class Converters {
    @TypeConverter
    fun captureTypeToString(value: CaptureType): String = value.name

    @TypeConverter
    fun stringToCaptureType(value: String): CaptureType = CaptureType.valueOf(value)

    @TypeConverter
    fun captureStatusToString(value: CaptureStatus): String = value.name

    @TypeConverter
    fun stringToCaptureStatus(value: String): CaptureStatus = CaptureStatus.valueOf(value)

    @TypeConverter
    fun mediaKindToString(value: MediaKind): String = value.name

    @TypeConverter
    fun stringToMediaKind(value: String): MediaKind = MediaKind.valueOf(value)

    @TypeConverter
    fun extractionKindToString(value: ExtractionKind): String = value.name

    @TypeConverter
    fun stringToExtractionKind(value: String): ExtractionKind = ExtractionKind.valueOf(value)

    @TypeConverter
    fun linkKindToString(value: LinkKind): String = value.name

    @TypeConverter
    fun stringToLinkKind(value: String): LinkKind = LinkKind.valueOf(value)

    @TypeConverter
    fun linkStateToString(value: LinkState): String = value.name

    @TypeConverter
    fun stringToLinkState(value: String): LinkState = LinkState.valueOf(value)

    @TypeConverter
    fun expenseSourceToString(value: ExpenseSource): String = value.name

    @TypeConverter
    fun stringToExpenseSource(value: String): ExpenseSource = ExpenseSource.valueOf(value)

    @TypeConverter
    fun pendingReceiptStateToString(value: PendingReceiptState): String = value.name

    @TypeConverter
    fun stringToPendingReceiptState(value: String): PendingReceiptState = PendingReceiptState.valueOf(value)

    @TypeConverter
    fun bankTxStateToString(value: BankTxState): String = value.name

    @TypeConverter
    fun stringToBankTxState(value: String): BankTxState = BankTxState.valueOf(value)

    @TypeConverter
    fun cardStatusToString(value: CardStatus): String = value.name

    @TypeConverter
    fun stringToCardStatus(value: String): CardStatus = CardStatus.valueOf(value)

    @TypeConverter
    fun cardKindToString(value: CardKind): String = value.name

    @TypeConverter
    fun stringToCardKind(value: String): CardKind = CardKind.valueOf(value)
}
