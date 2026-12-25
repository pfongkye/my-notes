package dev.pfongkye.ideas.data

import android.content.Context
import android.net.Uri
import dev.pfongkye.ideas.ai.StoredError
import dev.pfongkye.ideas.ai.pipeline.ProcessingQueue
import dev.pfongkye.ideas.draw.DrawingFiles
import dev.pfongkye.ideas.draw.PendingDrawing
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

    suspend fun registerVoiceCapture(capture: NewVoiceCapture, kind: CardKind = CardKind.IDEA) {
        dao.insertWithMedia(
            CaptureEntity(
                id = capture.captureId,
                type = CaptureType.VOICE,
                createdAt = capture.createdAt,
                updatedAt = capture.createdAt,
                status = CaptureStatus.RECORDING,
                error = null,
                requestedKind = kind,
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
     * when an item is unsupported or too large. [drawings] are stored as images with their strokes. [kind] is the card
     * kind the user asked for; other entry points leave it at IDEA.
     */
    suspend fun importCapture(
        uris: List<Uri>,
        sharedText: String? = null,
        drawings: List<PendingDrawing> = emptyList(),
        kind: CardKind = CardKind.IDEA,
    ): String {
        val captureId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val media = try {
            copyIn(captureId, uris, sharedText, now, drawings)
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
                requestedKind = kind,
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
    suspend fun attachMedia(captureId: String, uris: List<Uri>, drawings: List<PendingDrawing> = emptyList()) {
        val now = System.currentTimeMillis()
        val media = copyIn(captureId, uris, null, now, drawings)
        dao.attachMedia(captureId, media, now)
    }

    private suspend fun copyIn(
        captureId: String,
        uris: List<Uri>,
        sharedText: String?,
        now: Long,
        drawings: List<PendingDrawing> = emptyList(),
    ): List<MediaEntity> =
        withContext(Dispatchers.IO) {
            val dir = File(filesDir, "media/$captureId").apply { mkdirs() }
            val result = mutableListOf<MediaEntity>()
            try {
                uris.forEach { uri ->
                    val mime = MediaFiles.resolveMime(appContext, uri)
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
                drawings.forEach { drawing ->
                    val id = UUID.randomUUID().toString()
                    val target = File(dir, "$id.png")
                    drawing.png.inputStream().use { source -> copyCapped(source, target) }
                    drawing.strokes.copyTo(DrawingFiles.sidecarOf(target), overwrite = true)
                    result += mediaEntity(id, captureId, MediaKind.IMAGE, "media/$captureId/${target.name}", target.length(), now)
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
                result.forEach {
                    val file = File(filesDir, it.relativePath)
                    file.delete()
                    DrawingFiles.sidecarOf(file).delete()
                }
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

    /** The editable strokes of a stored drawing, or null when [mediaId] is a photo or an imported picture. */
    suspend fun drawingStrokes(mediaId: String): File? = withContext(Dispatchers.IO) {
        dao.getMediaById(mediaId)?.takeIf { it.kind == MediaKind.IMAGE }?.let { DrawingFiles.strokesOf(mediaFile(it)) }
    }

    /**
     * Replaces a stored drawing with an edited one and has the capture processed again. The capture
     * is marked as waiting first, so a crash during the swap still ends in a new reading (startup
     * re-queues waiting captures). The new files are written next to the old ones and swapped in
     * with the old PNG kept until the strokes are in place, so a failure restores the old drawing
     * and the PNG never ends up paired with other strokes. Returns false when the drawing no longer exists.
     */
    suspend fun replaceDrawing(mediaId: String, drawing: PendingDrawing): Boolean {
        val media = dao.getMediaById(mediaId)?.takeIf { it.kind == MediaKind.IMAGE } ?: return false
        val target = mediaFile(media)
        val sidecar = DrawingFiles.sidecarOf(target)
        val newPng = File(target.parentFile, "${target.name}.new")
        val newStrokes = File(sidecar.parentFile, "${sidecar.name}.new")
        val oldPng = File(target.parentFile, "${target.name}.old")
        withContext(Dispatchers.IO) {
            try {
                drawing.png.inputStream().use { copyCapped(it, newPng) }
                drawing.strokes.copyTo(newStrokes, overwrite = true)
            } catch (e: Exception) {
                newPng.delete()
                newStrokes.delete()
                throw e
            }
        }
        val now = System.currentTimeMillis()
        dao.markMediaReplaced(media.captureId, mediaId, newPng.length(), now)
        try {
            withContext(Dispatchers.IO) { swapDrawing(target, sidecar, newPng, newStrokes, oldPng) }
        } catch (e: Exception) {
            // The old drawing is back. Its reading was dropped, so read it again.
            dao.markMediaReplaced(media.captureId, mediaId, media.sizeBytes ?: target.length(), System.currentTimeMillis())
            queue.retry(media.captureId)
            throw e
        }
        queue.retry(media.captureId)
        return true
    }

    private fun swapDrawing(target: File, sidecar: File, newPng: File, newStrokes: File, oldPng: File) {
        val replace = java.nio.file.StandardCopyOption.REPLACE_EXISTING
        var backedUp = false
        try {
            java.nio.file.Files.move(target.toPath(), oldPng.toPath(), replace)
            backedUp = true
            java.nio.file.Files.move(newPng.toPath(), target.toPath(), replace)
            java.nio.file.Files.move(newStrokes.toPath(), sidecar.toPath(), replace)
            oldPng.delete()
        } catch (e: Exception) {
            if (backedUp) java.nio.file.Files.move(oldPng.toPath(), target.toPath(), replace)
            throw e
        } finally {
            newPng.delete()
            newStrokes.delete()
        }
    }

    /**
     * Reads the images, drawings and PDFs of a capture again with the current settings. Their old
     * OCR and diagram are dropped and the capture is queued, so the card is refreshed with the new
     * reading while edited fields are kept. Returns false when the capture has no such media.
     */
    suspend fun rereadImages(captureId: String): Boolean {
        if (!dao.markVisualMediaForReread(captureId, System.currentTimeMillis())) return false
        queue.retry(captureId)
        return true
    }

    /** Runs a FAILED capture again, resuming at the step that failed (R3.2). */
    suspend fun retry(captureId: String) {
        dao.updateCaptureStatus(captureId, CaptureStatus.QUEUED, null, System.currentTimeMillis())
        queue.retry(captureId)
    }

    /**
     * Stops processing of a capture. The job is cancelled, then the capture is marked FAILED with the "stopped"
     * error, but only while it is QUEUED or PROCESSING: a capture that just finished keeps its status. The
     * cancelled worker may still be unwinding, so the pipeline store writes DONE and the card only while the
     * capture is PROCESSING. What it saved before stays, so Retry resumes there. Files are untouched.
     */
    suspend fun stop(captureId: String) {
        queue.stop(captureId)
        dao.failIfActive(captureId, StoredError.encode(StoredError.STOPPED), System.currentTimeMillis())
    }

    /** Queues captures left unprocessed when the app last stopped. Safe to call repeatedly. */
    suspend fun enqueuePending() {
        val ids = dao.pendingCaptureIds()
        withContext(Dispatchers.IO) { ids.forEach { queue.refresh(it) } }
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
