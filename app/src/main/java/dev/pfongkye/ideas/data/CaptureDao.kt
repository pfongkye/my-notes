package dev.pfongkye.ideas.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
abstract class CaptureDao : SearchIndexDao() {

    @Insert
    abstract suspend fun insertCapture(capture: CaptureEntity)

    @Insert
    abstract suspend fun insertMedia(media: MediaEntity)

    @Transaction
    open suspend fun insertWithMedia(capture: CaptureEntity, media: MediaEntity) {
        insertCapture(capture)
        insertMedia(media)
    }

    @Query("SELECT * FROM media WHERE captureId = :captureId ORDER BY createdAt, id")
    abstract suspend fun listMedia(captureId: String): List<MediaEntity>

    @Query("SELECT * FROM media WHERE id = :mediaId")
    abstract suspend fun getMediaById(mediaId: String): MediaEntity?

    @Query("UPDATE media SET sizeBytes = :sizeBytes, updatedAt = :now WHERE id = :mediaId")
    abstract suspend fun updateMediaSize(mediaId: String, sizeBytes: Long, now: Long)

    /** Forgets what was read from a file, so the next processing run reads it again. */
    @Query("DELETE FROM extraction WHERE mediaId = :mediaId")
    protected abstract suspend fun deleteExtractionsForMedia(mediaId: String)

    /** The image of a capture changed: its old reading is dropped and the capture waits for processing again. */
    @Transaction
    open suspend fun markMediaReplaced(captureId: String, mediaId: String, sizeBytes: Long, now: Long) {
        updateMediaSize(mediaId, sizeBytes, now)
        deleteExtractionsForMedia(mediaId)
        updateCaptureStatus(captureId, CaptureStatus.QUEUED, null, now)
        reindexCardsOfCapture(captureId)
    }

    /** Renames a kind of extraction of a file. A row already holding the new kind is replaced. */
    @Query("UPDATE OR REPLACE extraction SET kind = :to WHERE mediaId = :mediaId AND kind = :from")
    protected abstract suspend fun renameExtractionKind(mediaId: String, from: ExtractionKind, to: ExtractionKind)

    /**
     * Sets the readings (OCR and diagram) of every image, drawing and PDF of a capture aside, as
     * previous readings, and queues it again. The previous readings are deleted when the new ones are saved. Other extractions, like a voice transcript, stay. Returns false, changing nothing, when
     * the capture has no such media.
     */
    @Transaction
    open suspend fun markVisualMediaForReread(captureId: String, now: Long): Boolean {
        val visual = listMedia(captureId).filter { it.kind == MediaKind.IMAGE || it.kind == MediaKind.PDF }
        if (visual.isEmpty()) return false
        visual.forEach {
            renameExtractionKind(it.id, ExtractionKind.OCR, ExtractionKind.OCR_PREVIOUS)
            renameExtractionKind(it.id, ExtractionKind.DIAGRAM, ExtractionKind.DIAGRAM_PREVIOUS)
        }
        updateCaptureStatus(captureId, CaptureStatus.QUEUED, null, now)
        reindexCardsOfCapture(captureId)
        return true
    }

    @Query("UPDATE capture SET type = :type, updatedAt = :now WHERE id = :id")
    abstract suspend fun updateCaptureType(id: String, type: CaptureType, now: Long)

    @Transaction
    open suspend fun insertWithMediaList(capture: CaptureEntity, media: List<MediaEntity>) {
        insertCapture(capture)
        media.forEach { insertMedia(it) }
    }

    /** Adds media to an existing capture and recomputes its type (AUDIO plus IMAGE/PDF is MIXED). */
    @Transaction
    open suspend fun attachMedia(captureId: String, media: List<MediaEntity>, now: Long) {
        media.forEach { insertMedia(it) }
        val type = captureTypeOf(listMedia(captureId).map { it.kind })
        if (type != null) updateCaptureType(captureId, type, now)
    }

    @Query(
        "UPDATE media SET durationMs = :durationMs, sizeBytes = :sizeBytes, updatedAt = :now WHERE id = :mediaId",
    )
    abstract suspend fun updateMediaStats(mediaId: String, durationMs: Long, sizeBytes: Long, now: Long)

    @Query("UPDATE capture SET status = :status, error = :error, updatedAt = :now WHERE id = :id")
    abstract suspend fun updateCaptureStatus(id: String, status: CaptureStatus, error: String?, now: Long)

    /** Marks a capture FAILED only while it is QUEUED or PROCESSING, so a finished capture keeps its status. Returns the rows changed. */
    @Query(
        "UPDATE capture SET status = :failed, error = :error, updatedAt = :now " +
            "WHERE id = :id AND status IN (:queued, :processing)",
    )
    abstract suspend fun failIfActive(
        id: String,
        error: String?,
        now: Long,
        failed: CaptureStatus = CaptureStatus.FAILED,
        queued: CaptureStatus = CaptureStatus.QUEUED,
        processing: CaptureStatus = CaptureStatus.PROCESSING,
    ): Int

    /** Sets DONE only while the capture is PROCESSING, so a stopped capture is not flipped back. Returns the rows changed. */
    @Query("UPDATE capture SET status = :done, error = NULL, updatedAt = :now WHERE id = :id AND status = :processing")
    abstract suspend fun doneIfProcessing(
        id: String,
        now: Long,
        done: CaptureStatus = CaptureStatus.DONE,
        processing: CaptureStatus = CaptureStatus.PROCESSING,
    ): Int

    @Transaction
    open suspend fun finishVoice(
        captureId: String,
        mediaId: String,
        durationMs: Long,
        sizeBytes: Long,
        now: Long,
    ) {
        updateMediaStats(mediaId, durationMs, sizeBytes, now)
        updateCaptureStatus(captureId, CaptureStatus.QUEUED, null, now)
    }

    @Transaction
    @Query("SELECT * FROM capture ORDER BY createdAt DESC")
    abstract fun observeAll(): Flow<List<CaptureWithMedia>>

    @Query("SELECT * FROM capture WHERE id = :id")
    abstract suspend fun getCapture(id: String): CaptureEntity?

    @Query("SELECT * FROM media WHERE captureId = :captureId AND kind = :kind LIMIT 1")
    abstract suspend fun getMedia(captureId: String, kind: MediaKind): MediaEntity?

    /** Captures that were waiting or were being processed when the app last stopped. */
    @Query("SELECT id FROM capture WHERE status IN ('QUEUED', 'PROCESSING')")
    abstract suspend fun pendingCaptureIds(): List<String>

    /** Deletes the capture and, through the cascade, its readings. The cards it fed lose that text from the index. */
    @Transaction
    open suspend fun deleteCapture(id: String) {
        val cardIds = cardIdsOfCapture(id)
        deleteCaptureRow(id)
        reindexCards(cardIds)
    }

    @Query("DELETE FROM capture WHERE id = :id")
    protected abstract suspend fun deleteCaptureRow(id: String)

    @Query(
        "UPDATE capture SET status = :failed, error = :error, updatedAt = :now WHERE status = :recording",
    )
    abstract suspend fun failInterrupted(
        error: String,
        now: Long,
        failed: CaptureStatus = CaptureStatus.FAILED,
        recording: CaptureStatus = CaptureStatus.RECORDING,
    )
}
