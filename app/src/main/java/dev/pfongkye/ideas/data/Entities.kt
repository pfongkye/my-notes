package dev.pfongkye.ideas.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class CaptureType { VOICE }

enum class CaptureStatus { RECORDING, QUEUED, PROCESSING, DONE, FAILED }

enum class MediaKind { AUDIO }

@Entity(tableName = "capture")
data class CaptureEntity(
    @PrimaryKey val id: String,
    val type: CaptureType,
    val createdAt: Long,
    val updatedAt: Long,
    val status: CaptureStatus,
    val error: String?,
)

@Entity(
    tableName = "media",
    foreignKeys = [
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("captureId")],
)
data class MediaEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    val kind: MediaKind,
    /** Path relative to the app's files directory, so the data survives path changes. */
    val relativePath: String,
    val durationMs: Long?,
    val sizeBytes: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

data class CaptureWithMedia(
    @Embedded val capture: CaptureEntity,
    @Relation(parentColumn = "id", entityColumn = "captureId")
    val media: List<MediaEntity>,
)
