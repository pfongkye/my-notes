package dev.pfongkye.ideas.data

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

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
    ],
    version = IdeasDatabase.VERSION,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
@TypeConverters(Converters::class)
abstract class IdeasDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao

    abstract fun cardDao(): CardDao

    companion object {
        /** Schema version. A backup made by a newer version is refused, an older one is migrated. */
        const val VERSION = 3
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
