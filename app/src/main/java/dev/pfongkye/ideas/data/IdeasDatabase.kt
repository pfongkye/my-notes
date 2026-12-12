package dev.pfongkye.ideas.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters

@Database(
    entities = [CaptureEntity::class, MediaEntity::class],
    version = 1,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class IdeasDatabase : RoomDatabase() {
    abstract fun captureDao(): CaptureDao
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
}
