package dev.pfongkye.ideas.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
        SearchIndexEntity::class,
        EmbeddingEntity::class,
        LinkEntity::class,
    ],
    version = IdeasDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
@TypeConverters(Converters::class)
abstract class IdeasDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao

    abstract fun cardDao(): CardDao

    abstract fun searchDao(): SearchDao

    abstract fun embeddingDao(): EmbeddingDao

    abstract fun linkDao(): LinkDao

    companion object {
        /** Schema version. A backup made by a newer version is refused, an older one is migrated. */
        const val VERSION = 5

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
                        "FOREIGN KEY(`from_card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , " +
                        "FOREIGN KEY(`to_card_id`) REFERENCES `card`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_link_from_card_id` ON `link` (`from_card_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_link_to_card_id` ON `link` (`to_card_id`)")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_link_from_card_id_to_card_id_kind` ON `link` (`from_card_id`, `to_card_id`, `kind`)",
                )
            }
        }

        /** Every migration that is not automatic. Register all of them wherever Room builds the database. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_3_4, MIGRATION_4_5)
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
    fun cardStatusToString(value: CardStatus): String = value.name

    @TypeConverter
    fun stringToCardStatus(value: String): CardStatus = CardStatus.valueOf(value)
}
