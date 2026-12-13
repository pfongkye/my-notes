package dev.pfongkye.ideas.data

import android.content.Context
import android.net.Uri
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
    private val appContext = context.applicationContext
    private val filesDir: File = appContext.filesDir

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

    /**
     * Undoes [registerVoiceCapture] and [attachMedia] after a failed save: removes the rows and the
     * attached files but keeps the recording, so the user can save again.
     */
    suspend fun rollbackVoiceCapture(capture: NewVoiceCapture) {
        dao.deleteCapture(capture.captureId)
        withContext(Dispatchers.IO) {
            capture.file.parentFile?.listFiles()?.filter { it != capture.file }?.forEach { it.deleteRecursively() }
        }
    }

    /** Media files of a capture, oldest first. */
    suspend fun listMedia(captureId: String): List<MediaEntity> = dao.listMedia(captureId)

    /**
     * Creates a capture from picked or shared content (images, PDFs, text) and queues it.
     * Content is copied into `files/media/<captureId>/`; the originals are only read.
     * [sharedText] is stored as a `.txt` media file. Throws [ImportException] and stores nothing
     * when an item is unsupported or too large.
     */
    suspend fun importCapture(uris: List<Uri>, sharedText: String? = null): String {
        val captureId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val media = try {
            copyIn(captureId, uris, sharedText, now)
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { File(filesDir, "media/$captureId").deleteRecursively() }
            throw e
        }
        if (media.isEmpty()) throw ImportException("Nothing to import")
        dao.insertWithMediaList(
            CaptureEntity(
                id = captureId,
                type = captureTypeOf(media.map { it.kind }) ?: CaptureType.TEXT,
                createdAt = now,
                updatedAt = now,
                status = CaptureStatus.QUEUED,
                error = null,
            ),
            media,
        )
        queue.enqueue(captureId)
        return captureId
    }

    /**
     * Adds images or PDFs to an existing capture, for example a photo taken while recording.
     * Does not queue processing: the voice capture is queued when the recording finishes.
     */
    suspend fun attachMedia(captureId: String, uris: List<Uri>) {
        val now = System.currentTimeMillis()
        val media = copyIn(captureId, uris, null, now)
        dao.attachMedia(captureId, media, now)
    }

    private suspend fun copyIn(captureId: String, uris: List<Uri>, sharedText: String?, now: Long): List<MediaEntity> =
        withContext(Dispatchers.IO) {
            val dir = File(filesDir, "media/$captureId").apply { mkdirs() }
            val result = mutableListOf<MediaEntity>()
            try {
                uris.forEach { uri ->
                    val mime = appContext.contentResolver.getType(uri)
                    val kind = MediaFiles.kindOf(mime)
                    val extension = mime?.let { MediaFiles.extensionOf(it) }
                    if (kind == null || extension == null || kind == MediaKind.AUDIO) {
                        throw ImportException("Unsupported file type")
                    }
                    val id = UUID.randomUUID().toString()
                    val target = File(dir, "$id.$extension")
                    val input = appContext.contentResolver.openInputStream(uri) ?: throw ImportException("Cannot open the file")
                    input.use { source -> copyCapped(source, target) }
                    result += mediaEntity(id, captureId, kind, "media/$captureId/${target.name}", target.length(), now)
                }
                if (!sharedText.isNullOrBlank()) {
                    val bytes = sharedText.toByteArray(Charsets.UTF_8)
                    if (bytes.size > MediaFiles.MAX_IMPORT_BYTES) throw ImportException("The text is too large")
                    val id = UUID.randomUUID().toString()
                    val target = File(dir, "$id.txt")
                    target.writeBytes(bytes)
                    result += mediaEntity(id, captureId, MediaKind.TEXT, "media/$captureId/${target.name}", bytes.size.toLong(), now)
                }
            } catch (e: Exception) {
                // Leave no half-imported files behind. Files of other media in the folder are not touched.
                result.forEach { File(filesDir, it.relativePath).delete() }
                throw e
            }
            result
        }

    private fun copyCapped(source: java.io.InputStream, target: File) {
        var total = 0L
        target.outputStream().use { out ->
            val buffer = ByteArray(COPY_BUFFER_BYTES)
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                total += read
                if (total > MediaFiles.MAX_IMPORT_BYTES) {
                    target.delete()
                    throw ImportException("The file is too large")
                }
                out.write(buffer, 0, read)
            }
        }
    }

    private fun mediaEntity(id: String, captureId: String, kind: MediaKind, path: String, size: Long, now: Long) =
        MediaEntity(id, captureId, kind, path, durationMs = null, sizeBytes = size, createdAt = now, updatedAt = now)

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
        const val COPY_BUFFER_BYTES = 64 * 1024
    }
}
