package dev.pfongkye.ideas.ai.ondevice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.coroutineContext

sealed class ModelDownloadException(message: String) : Exception(message) {
    class InsufficientSpace(val neededBytes: Long, val freeBytes: Long) :
        ModelDownloadException("Not enough free space: need $neededBytes bytes, have $freeBytes")

    /** 401 or 403: the model needs a Hugging Face token, or the licence has not been accepted on the site. */
    class AuthRequired(val code: Int) : ModelDownloadException("The server refused access (HTTP $code)")

    class Http(val code: Int) : ModelDownloadException("HTTP $code")

    class ChecksumMismatch : ModelDownloadException("The downloaded file does not match its checksum and was deleted")

    /** The file cannot be verified: the catalogue has no hash and the server sent none. Nothing is installed. */
    class Unverifiable : ModelDownloadException("No checksum is known for this file, so it was not installed")

    /** A local file error (disk full, file removed, move failed). Retrying the network does not help. */
    class Storage(cause: IOException) : ModelDownloadException("Storage error: ${cause.javaClass.simpleName}")

    class Network(cause: IOException) : ModelDownloadException("Network error: ${cause.javaClass.simpleName}")
}

/**
 * The ONE place that downloads models, and the only network use of the on-device feature.
 * A download sends no user data: the request carries the model URL, an HTTP Range header and, when the
 * user saved one, the Hugging Face token as an Authorization header. The token is sent only to the
 * hosts in [tokenHosts] (the host of the first request), never to hosts reached by a redirect: Hugging
 * Face redirects to signed CDN URLs, which must not receive it.
 *
 * Behaviour:
 *  - resumes a `.part` file with an HTTP Range request, and starts over when the server ignores Range (200);
 *  - checks free space (size to fetch plus [spaceMarginBytes]) before writing;
 *  - hashes the whole file with SHA-256 and compares it to the catalogue hash, or when that is null to
 *    the Hugging Face `X-Linked-Etag` header (the LFS etag is the SHA-256 of the file);
 *  - fails closed: with no catalogue hash and no valid `X-Linked-Etag` it stops before reading the body;
 *  - deletes a file whose hash differs and renames the verified file to its final name atomically.
 */
class ModelDownloader(
    client: OkHttpClient,
    private val store: ModelStore,
    private val freeSpace: (File) -> Long,
    private val token: () -> String?,
    private val tokenHosts: Set<String> = setOf("huggingface.co"),
    private val spaceMarginBytes: Long = DEFAULT_SPACE_MARGIN_BYTES,
) {
    private val client = client.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** Downloads and installs [model]. [onProgress] gets (bytes on disk, total bytes or -1). Returns the installed file. */
    suspend fun download(model: CatalogueModel, onProgress: (Long, Long) -> Unit = { _, _ -> }): File =
        withContext(Dispatchers.IO) {
            val dir = store.modelDir(model).also { it.mkdirs() }
            val part = store.partFile(model)
            try {
                val meta = ResponseMeta()
                fetch(model, part, meta, onProgress)
                val expected = expectedHash(model, meta)
                if (expected == null) {
                    part.delete() // only reached when the part file was already complete: nothing left to resume
                    throw ModelDownloadException.Unverifiable()
                }
                verifyAndInstall(model, part, expected)
            } catch (e: CancellationException) {
                throw e // keep the .part file so a later start resumes
            } catch (e: ModelDownloadException.ChecksumMismatch) {
                part.delete()
                throw e
            } catch (e: ModelDownloadException.Storage) {
                // Deleting a model cancels the work and removes its folder, which looks like a storage error.
                coroutineContext.ensureActive()
                throw e
            } finally {
                dir.takeIf { it.listFiles().isNullOrEmpty() }?.delete()
            }
        }

    /** What the responses of one download said about the file. Per download, so downloads can run side by side. */
    private class ResponseMeta {
        var linkedEtag: String? = null
    }

    private fun expectedHash(model: CatalogueModel, meta: ResponseMeta): String? {
        model.sha256?.let { return it }
        return meta.linkedEtag?.trim()?.removePrefix("W/")?.trim('"')?.lowercase()?.takeIf { HEX64.matches(it) }
    }

    private suspend fun fetch(model: CatalogueModel, part: File, meta: ResponseMeta, onProgress: (Long, Long) -> Unit) {
        var offset = if (part.isFile) part.length() else 0L
        var restarted = false
        while (true) {
            val response = open(model, offset, meta)
            response.use { r ->
                when {
                    r.code == 416 -> {
                        val total = r.header("Content-Range")?.substringAfter("*/", "")?.toLongOrNull()
                        if (total != null && total == offset) {
                            onProgress(offset, total)
                            return // the part file is already complete, verification decides
                        }
                        if (restarted) throw ModelDownloadException.Http(416)
                        restarted = true
                        part.delete()
                        offset = 0
                        return@use
                    }
                    r.code == 401 || r.code == 403 -> throw ModelDownloadException.AuthRequired(r.code)
                    r.code == 206 || r.code == 200 -> {
                        // Fail closed before the first body byte: the expected hash is known from the headers.
                        // An existing .part file is left untouched.
                        if (expectedHash(model, meta) == null) throw ModelDownloadException.Unverifiable()
                        val resumed = r.code == 206 && offset > 0 && rangeStart(r) == offset
                        if (!resumed) {
                            if (r.code == 206 && offset > 0) throw ModelDownloadException.Http(206)
                            if (part.exists()) part.delete()
                            offset = 0
                        }
                        val remaining = r.body.contentLength()
                        val total = if (remaining >= 0) offset + remaining else -1L
                        checkSpace(model, part, total)
                        write(r, part, offset, total, onProgress)
                        return
                    }
                    else -> throw ModelDownloadException.Http(r.code)
                }
            }
        }
    }

    private fun rangeStart(r: Response): Long? =
        r.header("Content-Range")?.substringAfter("bytes ", "")?.substringBefore('-')?.trim()?.toLongOrNull()

    private fun checkSpace(model: CatalogueModel, part: File, total: Long) {
        val onDisk = if (part.isFile) part.length() else 0L
        val size = if (total >= 0) total else model.expectedSizeBytes ?: return
        val needed = (size - onDisk).coerceAtLeast(0) + spaceMarginBytes
        val free = freeSpace(part.parentFile ?: part)
        if (free < needed) throw ModelDownloadException.InsufficientSpace(needed, free)
    }

    private suspend fun write(r: Response, part: File, offset: Long, total: Long, onProgress: (Long, Long) -> Unit) {
        var written = offset
        try {
            RandomAccessFile(part, "rw").use { file ->
                file.seek(offset)
                file.channel.truncate(offset)
                val buffer = ByteArray(BUFFER_SIZE)
                val source = r.body.byteStream()
                while (true) {
                    coroutineContext.ensureActive()
                    val n = try {
                        source.read(buffer)
                    } catch (e: IOException) {
                        coroutineContext.ensureActive()
                        throw ModelDownloadException.Network(e)
                    }
                    if (n < 0) break
                    file.write(buffer, 0, n)
                    written += n
                    onProgress(written, total)
                }
            }
        } catch (e: IOException) {
            throw ModelDownloadException.Storage(e) // only local file calls reach here: socket reads are mapped above
        }
        if (total >= 0 && written != total) throw ModelDownloadException.Network(IOException("Incomplete download"))
    }

    private suspend fun open(model: CatalogueModel, offset: Long, meta: ResponseMeta): Response {
        var url = model.url
        val firstHost = Request.Builder().url(url).build().url.host
        val firstHttps = Request.Builder().url(url).build().url.isHttps
        var sendToken = firstHost in tokenHosts
        repeat(MAX_REDIRECTS + 1) { hop ->
            val builder = Request.Builder().url(url).header("Accept-Encoding", "identity")
            if (offset > 0) builder.header("Range", "bytes=$offset-")
            if (sendToken) token()?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
            val response = execute(builder.build())
            if (meta.linkedEtag == null) meta.linkedEtag = response.header("X-Linked-Etag")
            if (response.code in REDIRECT_CODES) {
                val location = response.header("Location")
                response.close()
                if (location == null || hop == MAX_REDIRECTS) throw ModelDownloadException.Http(response.code)
                val next = response.request.url.resolve(location) ?: throw ModelDownloadException.Http(response.code)
                // Once dropped, the token is never sent again, and never over a downgrade from https.
                if (sendToken && !keepsToken(firstHost, firstHttps, next)) sendToken = false
                url = next.toString()
            } else {
                return response
            }
        }
        throw ModelDownloadException.Http(310)
    }

    private suspend fun execute(request: Request): Response = try {
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) = continuation.resume(response)
            })
        }
    } catch (e: IOException) {
        throw ModelDownloadException.Network(e)
    }

    private suspend fun verifyAndInstall(model: CatalogueModel, part: File, expected: String): File {
        try {
            val context = coroutineContext
            val actual = sha256(part) { context.ensureActive() }
            if (!actual.equals(expected, ignoreCase = true)) throw ModelDownloadException.ChecksumMismatch()
            val target = store.installedFile(model)
            Files.move(part.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return target
        } catch (e: IOException) {
            throw ModelDownloadException.Storage(e)
        }
    }

    companion object {
        const val DEFAULT_SPACE_MARGIN_BYTES = 256L * 1024 * 1024
        private const val BUFFER_SIZE = 64 * 1024
        private const val MAX_REDIRECTS = 5
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val HEX64 = Regex("[0-9a-f]{64}")

        /** The token stays on the first host, and is dropped on a downgrade from https to http. */
        internal fun keepsToken(firstHost: String, firstHttps: Boolean, next: okhttp3.HttpUrl): Boolean =
            next.host == firstHost && (next.isHttps || !firstHttps)

        fun sha256(file: File, check: () -> Unit = {}): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    check()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
