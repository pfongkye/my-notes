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

    companion object {
        /** Schema version. A backup made by a newer version is refused, an older one is migrated. */
        const val VERSION = 4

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

        /** Every migration that is not automatic. Register all of them wherever Room builds the database. */
        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_3_4)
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
    fun cardStatusToString(value: CardStatus): String = value.name

    @TypeConverter
    fun stringToCardStatus(value: String): CardStatus = CardStatus.valueOf(value)
}
