package dev.pfongkye.ideas.data

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Junction
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class CaptureType { VOICE, IMAGE, PDF, TEXT, MIXED }

enum class CaptureStatus { RECORDING, QUEUED, PROCESSING, DONE, FAILED }

/** TEXT is a shared text stored as a `.txt` file, so the original is kept like any other media. */
enum class MediaKind { AUDIO, IMAGE, PDF, TEXT }

/**
 * OCR_PREVIOUS and DIAGRAM_PREVIOUS hold the reading that "Relire" replaces. They stay until the new
 * reading is saved, so a failed re-read loses nothing, and are shown only while no new reading exists.
 */
enum class ExtractionKind { TRANSCRIPT, OCR, DIAGRAM, OCR_PREVIOUS, DIAGRAM_PREVIOUS }

enum class CardStatus { INBOX, KEPT, ARCHIVED }

/** What a card is for. IDEA is the original behaviour, TODO opens its checklist, NOTE is a plain note. */
enum class CardKind { IDEA, TODO, NOTE }

@Entity(tableName = "capture")
data class CaptureEntity(
    @PrimaryKey val id: String,
    val type: CaptureType,
    val createdAt: Long,
    val updatedAt: Long,
    val status: CaptureStatus,
    val error: String?,
    /** The kind the user chose in the composer. The pipeline copies it to the card it makes. */
    @ColumnInfo(defaultValue = "'IDEA'") val requestedKind: CardKind = CardKind.IDEA,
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

/** Text extracted from a capture. One row per capture, kind and media file, so a step can be skipped on resume. */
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
    indices = [Index(value = ["captureId", "kind", "mediaId"], unique = true)],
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
    @ColumnInfo(defaultValue = "'IDEA'") val kind: CardKind = CardKind.IDEA,
    /** Event start, epoch ms UTC. Null when the card has no event date. */
    val eventStartAt: Long? = null,
    val eventEndAt: Long? = null,
    @ColumnInfo(defaultValue = "0") val eventAllDay: Boolean = false,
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

/**
 * One checklist item of a card. [dueAt] is epoch ms UTC. When [dueHasTime] is false only the day counts and the
 * reminder is at 09:00 local time.
 */
@Entity(
    tableName = "card_task",
    foreignKeys = [
        ForeignKey(
            entity = CardEntity::class,
            parentColumns = ["id"],
            childColumns = ["cardId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("cardId"), Index("dueAt")],
)
data class CardTaskEntity(
    @PrimaryKey val id: String,
    val cardId: String,
    val text: String,
    val done: Boolean,
    val dueAt: Long?,
    @ColumnInfo(defaultValue = "0") val dueHasTime: Boolean,
    val position: Int,
    val createdAt: Long,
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
    @Relation(parentColumn = "id", entityColumn = "cardId")
    val tasks: List<CardTaskEntity> = emptyList(),
)

/**
 * The capture type for a set of media. AUDIO with IMAGE or PDF is MIXED. A shared text next to
 * other media is stored as media too, but it does not change the type of an image or voice capture.
 */
fun captureTypeOf(kinds: Collection<MediaKind>): CaptureType? {
    val audio = MediaKind.AUDIO in kinds
    val visual = kinds.any { it == MediaKind.IMAGE || it == MediaKind.PDF }
    return when {
        audio && visual -> CaptureType.MIXED
        audio -> CaptureType.VOICE
        MediaKind.IMAGE in kinds && MediaKind.PDF in kinds -> CaptureType.MIXED
        MediaKind.IMAGE in kinds -> CaptureType.IMAGE
        MediaKind.PDF in kinds -> CaptureType.PDF
        MediaKind.TEXT in kinds -> CaptureType.TEXT
        else -> null
    }
}
