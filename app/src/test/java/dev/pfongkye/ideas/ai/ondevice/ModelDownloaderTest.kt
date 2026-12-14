package dev.pfongkye.ideas.ai.ondevice

import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest

class ModelDownloaderTest {
    private val content = ByteArray(10_000) { (it * 31 % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") { "%02x".format(it) }
    private val store = ModelStore(tempDir())
    private val requests = mutableListOf<RecordedRequest>()
    private val server = MockWebServer()

    @After
    fun tearDown() = server.close()

    private fun serve(handler: (RecordedRequest) -> MockResponse) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                return handler(request)
            }
        }
        server.start()
    }

    private fun full(extra: Map<String, String> = emptyMap()): MockResponse =
        MockResponse.Builder().code(200).body(Buffer().write(content)).apply { extra.forEach { (k, v) -> addHeader(k, v) } }.build()

    /** A server that honours Range like a normal file host. */
    private fun rangeAware(request: RecordedRequest): MockResponse {
        val range = request.headers["Range"] ?: return full()
        val start = range.removePrefix("bytes=").removeSuffix("-").toInt()
        if (start >= content.size) {
            return MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${content.size}").build()
        }
        return MockResponse.Builder().code(206)
            .addHeader("Content-Range", "bytes $start-${content.size - 1}/${content.size}")
            .body(Buffer().write(content.copyOfRange(start, content.size))).build()
    }

    private fun model(sha: String? = hash, path: String = "/m.bin", host: String = "localhost") =
        testModel(sha256 = sha, url = "http://$host:${server.port}$path")

    private fun downloader(
        free: Long = Long.MAX_VALUE,
        token: String? = null,
        tokenHosts: Set<String> = setOf("localhost"),
    ) = ModelDownloader(OkHttpClient(), store, { free }, { token }, tokenHosts, spaceMarginBytes = 1000)

    private fun writePart(model: CatalogueModel, bytes: Int) {
        store.modelDir(model).mkdirs()
        store.partFile(model).writeBytes(content.copyOf(bytes))
    }

    @Test
    fun downloadsVerifiesAndInstalls() = runTest {
        serve { full() }
        val m = model()
        val progress = mutableListOf<Long>()
        val file = downloader().download(m) { bytes, _ -> progress += bytes }
        assertArrayEquals(content, file.readBytes())
        assertEquals(store.installedFile(m), file)
        assertFalse(store.partFile(m).exists())
        assertEquals(content.size.toLong(), progress.last())
    }

    @Test
    fun usesLinkedEtagWhenCatalogueHashIsNull() = runTest {
        serve { full(mapOf("X-Linked-Etag" to "\"$hash\"")) }
        val m = model(sha = null)
        downloader().download(m)
        assertTrue(store.isInstalled(m))
    }

    @Test
    fun linkedEtagMismatchDeletesTheFile() = runTest {
        serve { full(mapOf("X-Linked-Etag" to "\"${"0".repeat(64)}\"")) }
        val m = model(sha = null)
        try {
            downloader().download(m)
            fail("expected mismatch")
        } catch (_: ModelDownloadException.ChecksumMismatch) {
        }
        assertEquals(ModelFileState.NotInstalled, store.state(m))
        assertEquals(0L, store.totalUsedBytes())
    }

    @Test
    fun catalogueHashMismatchDeletesTheFile() = runTest {
        serve { full() }
        val m = model(sha = "f".repeat(64))
        try {
            downloader().download(m)
            fail("expected mismatch")
        } catch (_: ModelDownloadException.ChecksumMismatch) {
        }
        assertEquals(ModelFileState.NotInstalled, store.state(m))
    }

    @Test
    fun refusesToInstallWithoutAnyKnownHash() = runTest {
        serve { full() }
        val m = model(sha = null)
        try {
            downloader().download(m)
            fail("expected unverifiable")
        } catch (_: ModelDownloadException.Unverifiable) {
        }
        assertFalse(store.isInstalled(m))
        assertFalse(store.partFile(m).exists())
    }

    @Test
    fun unverifiableFailsBeforeReadingTheBody() = runTest {
        serve { full() }
        val m = model(sha = null)
        var progressCalls = 0
        try {
            downloader().download(m) { _, _ -> progressCalls++ }
            fail("expected unverifiable")
        } catch (_: ModelDownloadException.Unverifiable) {
        }
        assertEquals(0, progressCalls)
        assertFalse(store.partFile(m).exists())
    }

    @Test
    fun unverifiableKeepsAnExistingPartFile() = runTest {
        serve { rangeAware(it) }
        val m = model(sha = null)
        writePart(m, 4000)
        try {
            downloader().download(m)
            fail("expected unverifiable")
        } catch (_: ModelDownloadException.Unverifiable) {
        }
        assertEquals(4000L, store.partFile(m).length())
    }

    @Test
    fun localFileErrorIsStorageNotNetwork() = runTest {
        serve { full() }
        val m = model()
        store.partFile(m).mkdirs() // a non-empty directory where the part file should be
        store.partFile(m).resolve("child").writeText("x")
        try {
            downloader().download(m)
            fail("expected storage error")
        } catch (_: ModelDownloadException.Storage) {
        }
    }

    @Test
    fun installFailureIsStorageError() = runTest {
        serve { full() }
        val m = model()
        store.installedFile(m).mkdirs()
        store.installedFile(m).resolve("child").writeText("x") // non-empty directory blocks the move
        try {
            downloader().download(m)
            fail("expected storage error")
        } catch (_: ModelDownloadException.Storage) {
        }
    }

    @Test
    fun mismatched206IsRejected() = runTest {
        serve {
            MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-${content.size - 1}/${content.size}")
                .body(Buffer().write(content)).build()
        }
        val m = model()
        writePart(m, 4000)
        try {
            downloader().download(m)
            fail("expected http error")
        } catch (e: ModelDownloadException.Http) {
            assertEquals(206, e.code)
        }
    }

    @Test
    fun resumesWithRangeAndServer206() = runTest {
        serve(::rangeAware)
        val m = model()
        writePart(m, 4000)
        val file = downloader().download(m)
        assertEquals("bytes=4000-", requests.single().headers["Range"])
        assertArrayEquals(content, file.readBytes())
    }

    @Test
    fun serverIgnoringRangeRestartsFromZero() = runTest {
        serve { full() }
        val m = model()
        writePart(m, 4000)
        val file = downloader().download(m)
        assertEquals("bytes=4000-", requests.single().headers["Range"])
        assertArrayEquals(content, file.readBytes())
    }

    @Test
    fun http416WithCompletePartFileVerifiesIt() = runTest {
        serve(::rangeAware)
        val m = model()
        writePart(m, content.size)
        downloader().download(m)
        assertTrue(store.isInstalled(m))
        assertEquals(1, requests.size)
    }

    @Test
    fun http416WithStalePartFileStartsOver() = runTest {
        var calls = 0
        serve {
            if (calls++ == 0) {
                MockResponse.Builder().code(416).addHeader("Content-Range", "bytes */${content.size}").build()
            } else {
                full()
            }
        }
        val m = model()
        writePart(m, 5000)
        val file = downloader().download(m)
        assertNull(requests[1].headers["Range"])
        assertArrayEquals(content, file.readBytes())
    }

    @Test
    fun refusesWhenThereIsNotEnoughSpace() = runTest {
        serve { full() }
        val m = model()
        try {
            downloader(free = 5000).download(m)
            fail("expected InsufficientSpace")
        } catch (e: ModelDownloadException.InsufficientSpace) {
            assertEquals(content.size + 1000L, e.neededBytes)
            assertEquals(5000L, e.freeBytes)
        }
        assertEquals(0L, store.totalUsedBytes())
    }

    @Test
    fun spaceCheckCountsBytesAlreadyOnDisk() = runTest {
        serve(::rangeAware)
        val m = model()
        writePart(m, 9000)
        // Needs 1000 left plus the 1000 margin.
        downloader(free = 2000).download(m)
        assertTrue(store.isInstalled(m))
    }

    @Test
    fun forbiddenMeansAuthRequired() = runTest {
        serve { MockResponse.Builder().code(403).build() }
        try {
            downloader().download(model())
            fail("expected AuthRequired")
        } catch (e: ModelDownloadException.AuthRequired) {
            assertEquals(403, e.code)
        }
    }

    @Test
    fun otherHttpErrorsAreReported() = runTest {
        serve { MockResponse.Builder().code(500).build() }
        try {
            downloader().download(model())
            fail("expected Http")
        } catch (e: ModelDownloadException.Http) {
            assertEquals(500, e.code)
        }
    }

    @Test
    fun sendsTokenToTheModelHostOnly() = runTest {
        serve { full() }
        downloader(token = "hf_secret").download(model())
        assertEquals("Bearer hf_secret", requests.single().headers["Authorization"])
    }

    @Test
    fun doesNotSendTokenToHostsNotInTheAllowList() = runTest {
        serve { full() }
        downloader(token = "hf_secret", tokenHosts = setOf("huggingface.co")).download(model())
        assertNull(requests.single().headers["Authorization"])
    }

    @Test
    fun doesNotLeakTokenOnRedirectToAnotherHost() = runTest {
        serve { request ->
            if (request.url.encodedPath == "/start") {
                MockResponse.Builder().code(302)
                    .addHeader("Location", "http://127.0.0.1:${server.port}/cdn.bin")
                    .addHeader("X-Linked-Etag", "\"$hash\"")
                    .build()
            } else {
                full()
            }
        }
        val m = model(sha = null, path = "/start")
        downloader(token = "hf_secret").download(m)
        assertEquals("Bearer hf_secret", requests[0].headers["Authorization"])
        assertEquals("/cdn.bin", requests[1].url.encodedPath)
        assertNull(requests[1].headers["Authorization"])
        assertTrue(store.isInstalled(m))
    }

    @Test
    fun doesNotSendTokenWhenRedirectedBackToTheOriginalHostAfterLeaving() = runTest {
        serve { request ->
            when (request.url.encodedPath) {
                "/start" -> MockResponse.Builder().code(302).addHeader("Location", "http://127.0.0.1:${server.port}/hop").build()
                "/hop" -> MockResponse.Builder().code(302).addHeader("Location", "http://localhost:${server.port}/back.bin").build()
                else -> full()
            }
        }
        downloader(token = "hf_secret").download(model(path = "/start"))
        assertEquals("Bearer hf_secret", requests[0].headers["Authorization"])
        assertNull(requests[1].headers["Authorization"])
        assertNull(requests[2].headers["Authorization"])
    }

    @Test
    fun cancellationKeepsThePartFileForResume() = runTest {
        serve { full() }
        val m = model()
        val job = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            downloader().download(m) { bytes, _ ->
                if (bytes > 0) {
                    job.complete(Unit)
                    throw kotlinx.coroutines.CancellationException("stop")
                }
            }
            fail("expected cancellation")
        } catch (_: kotlinx.coroutines.CancellationException) {
        }
        assertTrue(job.isCompleted)
        assertTrue(store.partFile(m).exists())
        assertFalse(store.isInstalled(m))
    }

    @Test
    fun tokenIsDroppedOnHttpsToHttpDowngrade() {
        val https = okhttp3.HttpUrl.Builder().scheme("https").host("huggingface.co").build()
        val http = okhttp3.HttpUrl.Builder().scheme("http").host("huggingface.co").build()
        val other = okhttp3.HttpUrl.Builder().scheme("https").host("cdn.example.com").build()
        assertTrue(ModelDownloader.keepsToken("huggingface.co", true, https))
        assertFalse(ModelDownloader.keepsToken("huggingface.co", true, http))
        assertFalse(ModelDownloader.keepsToken("huggingface.co", true, other))
    }

    @Test
    fun sha256OfFile() {
        val f = tempDir().resolve("x").apply { writeBytes(content) }
        assertEquals(hash, ModelDownloader.sha256(f))
    }
}
