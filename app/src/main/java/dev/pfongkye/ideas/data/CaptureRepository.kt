package dev.pfongkye.ideas.data

import android.content.Context
import dev.pfongkye.ideas.ai.pipeline.ProcessingQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** A voice capture whose file location is reserved but not yet saved in the database. */
data class NewVoiceCapture(
    val captureId: String,
    val mediaId: String,
    val file: File,
    val createdAt: Long,
)

class CaptureRepository(
    context: Context,
    private val dao: CaptureDao,
    private val queue: ProcessingQueue,
) {
    private val filesDir: File = context.applicationContext.filesDir

    fun observeCaptures(): Flow<List<CaptureWithMedia>> = dao.observeAll()

    fun mediaFile(media: MediaEntity): File = File(filesDir, media.relativePath)

    /** Reserves ids and a file path. Does no database work, so recording can start immediately. */
    fun prepareVoiceCapture(): NewVoiceCapture {
        val captureId = UUID.randomUUID().toString()
        val dir = File(filesDir, "media/$captureId").apply { mkdirs() }
        return NewVoiceCapture(
            captureId = captureId,
            mediaId = UUID.randomUUID().toString(),
            file = File(dir, AUDIO_FILE_NAME),
            createdAt = System.currentTimeMillis(),
        )
    }

    suspend fun registerVoiceCapture(capture: NewVoiceCapture) {
        dao.insertWithMedia(
            CaptureEntity(
                id = capture.captureId,
                type = CaptureType.VOICE,
                createdAt = capture.createdAt,
                updatedAt = capture.createdAt,
                status = CaptureStatus.RECORDING,
                error = null,
            ),
            MediaEntity(
                id = capture.mediaId,
                captureId = capture.captureId,
                kind = MediaKind.AUDIO,
                relativePath = "media/${capture.captureId}/$AUDIO_FILE_NAME",
                durationMs = null,
                sizeBytes = null,
                createdAt = capture.createdAt,
                updatedAt = capture.createdAt,
            ),
        )
    }

    /** Marks the recording as saved and waiting for processing. */
    suspend fun finishVoiceCapture(capture: NewVoiceCapture, durationMs: Long) {
        dao.finishVoice(
            captureId = capture.captureId,
            mediaId = capture.mediaId,
            durationMs = durationMs,
            sizeBytes = capture.file.length(),
            now = System.currentTimeMillis(),
        )
        queue.enqueue(capture.captureId)
    }

    /** Runs a FAILED capture again, resuming at the step that failed (R3.2). */
    suspend fun retry(captureId: String) {
        dao.updateCaptureStatus(captureId, CaptureStatus.QUEUED, null, System.currentTimeMillis())
        queue.retry(captureId)
    }

    /** Queues captures left unprocessed when the app last stopped. Safe to call repeatedly. */
    suspend fun enqueuePending() {
        dao.pendingCaptureIds().forEach { queue.enqueue(it) }
    }

    suspend fun markFailed(captureId: String, error: String) {
        dao.updateCaptureStatus(captureId, CaptureStatus.FAILED, error, System.currentTimeMillis())
    }

    /** Deletes the capture row, its media rows and its files on disk. */
    suspend fun delete(captureId: String) {
        dao.deleteCapture(captureId)
        withContext(Dispatchers.IO) { File(filesDir, "media/$captureId").deleteRecursively() }
    }

    /** Recordings left in RECORDING state after the process died cannot be resumed. */
    suspend fun failInterruptedRecordings() {
        dao.failInterrupted(error = "Recording was interrupted", now = System.currentTimeMillis())
    }

    private companion object {
        const val AUDIO_FILE_NAME = "audio.m4a"
    }
}
