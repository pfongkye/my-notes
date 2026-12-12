package dev.pfongkye.ideas.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class CaptureType { VOICE }

enum class CaptureStatus { RECORDING, QUEUED, PROCESSING, DONE, FAILED }

enum class MediaKind { AUDIO }

enum class ExtractionKind { TRANSCRIPT }

enum class CardStatus { INBOX, KEPT, ARCHIVED }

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

/** Text extracted from a capture. One row per capture and kind, so a step can be skipped on resume. */
@Entity(
    tableName = "extraction",
    foreignKeys = [
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["captureId", "kind"], unique = true)],
)
data class ExtractionEntity(
    @PrimaryKey val id: String,
    val captureId: String,
    val mediaId: String?,
    val kind: ExtractionKind,
    val text: String,
    val provider: String,
    val model: String,
    /** BCP-47 language hint used for the request, null when auto. */
    val language: String?,
    val createdAt: Long,
)

@Entity(tableName = "card")
data class CardEntity(
    @PrimaryKey val id: String,
    val title: String,
    val summary: String,
    val bodyMd: String,
    val status: CardStatus,
    val createdAt: Long,
    val updatedAt: Long,
    /** Comma separated names of fields the user edited: title, summary, body, tags, questions. */
    val userEditedFields: String,
    /** Prompt file that produced the draft, for traceability. */
    val promptVersion: String,
)

@Entity(
    tableName = "card_capture",
    primaryKeys = ["cardId", "captureId"],
    foreignKeys = [
        ForeignKey(
            entity = CardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CaptureEntity::class,
            parentColumns = ["id"],
            childColumns = ["captureId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("captureId")],
)
data class CardCaptureEntity(val cardId: String, val captureId: String)

@Entity(tableName = "tag", indices = [Index(value = ["name"], unique = true)])
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
)

@Entity(
    tableName = "card_tag",
    primaryKeys = ["cardId", "tagId"],
    foreignKeys = [
        ForeignKey(
            entity = CardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tagId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("tagId")],
)
data class CardTagEntity(val cardId: String, val tagId: Long)

@Entity(
    tableName = "question",
    foreignKeys = [
        ForeignKey(
            entity = CardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("cardId")],
)
data class QuestionEntity(
    @PrimaryKey val id: String,
    val cardId: String,
    val text: String,
    val resolved: Boolean,
    val position: Int,
)

data class CardWithDetails(
    @Embedded val card: CardEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(CardTagEntity::class, parentColumn = "cardId", entityColumn = "tagId"),
    )
    val tags: List<TagEntity>,
    @Relation(parentColumn = "id", entityColumn = "cardId")
    val questions: List<QuestionEntity>,
)
