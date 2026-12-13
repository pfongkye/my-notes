package dev.pfongkye.ideas.ai

import kotlinx.coroutines.test.runTest
import okhttp3.Request
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CloudGatewayTest {
    private fun Request.Builder.on(server: mockwebserver3.MockWebServer) = url(server.url("/x"))

    private suspend fun CloudGateway.ping(server: mockwebserver3.MockWebServer): CloudResponse =
        send(Capability.STRUCTURING, Provider.OPENAI) { key ->
            Request.Builder().on(server).header("Authorization", "Bearer $key").build()
        }

    private suspend fun expectFailure(block: suspend () -> Unit): AiException {
        try {
            block()
        } catch (e: AiException) {
            return e
        }
        fail("expected AiException")
        throw AssertionError()
    }

    @Test
    fun blockedWhenOnDeviceOnly_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure { gatewayFor(FakeConfig(onDeviceOnly = true)).ping(server) }
        assertTrue(e is AiException.CloudBlocked)
        assertFalse(e.retryable)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blockedWhenCapabilityIsOnDevice_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val config = FakeConfig(modes = mutableMapOf(Capability.STRUCTURING to ProcessingMode.ON_DEVICE))
        val e = expectFailure { gatewayFor(config).ping(server) }
        assertTrue(e is AiException.CloudBlocked)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blockedWhenKeyMissing_noRequestSent() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure { gatewayFor(FakeConfig(), InMemorySecretStore()).ping(server) }
        assertTrue(e is AiException.MissingApiKey)
        assertFalse(e.retryable)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun blankKeyCountsAsMissing() = runTest {
        val server = newServer(json("{}"))
        val e = expectFailure {
            gatewayFor(FakeConfig(), InMemorySecretStore(mapOf(Provider.OPENAI to "  "))).ping(server)
        }
        assertTrue(e is AiException.MissingApiKey)
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun successPassesKeyToBuilderAndReturnsBody() = runTest {
        val server = newServer(json("""{"ok":true}"""))
        val response = gatewayFor(FakeConfig()).ping(server)
        assertEquals("""{"ok":true}""", response.body)
        assertEquals("Bearer $TEST_KEY", server.takeRequest().headers["Authorization"])
        server.close()
    }

    @Test
    fun httpStatusesMapToRetryableOrPermanent() = runTest {
        val expectations = mapOf(
            408 to true, 429 to true, 500 to true, 503 to true,
            400 to false, 401 to false, 403 to false, 404 to false,
        )
        for ((code, retryable) in expectations) {
            // OkHttp itself repeats a request once after a 408, so queue two replies.
            val reply = json("""{"error":"$TEST_KEY secret transcript words"}""", code)
            val server = newServer(reply, reply)
            val e = expectFailure { gatewayFor(FakeConfig()).ping(server) }
            assertTrue(e is AiException.Http)
            assertEquals("code $code", retryable, e.retryable)
            assertEquals(code, (e as AiException.Http).code)
            assertFalse(e.message.orEmpty().contains(TEST_KEY))
            assertFalse(e.message.orEmpty().contains("transcript"))
            server.close()
        }
    }

    @Test
    fun badKeyCharactersNeverEscapeInAMessage() = runTest {
        val server = newServer()
        val gateway = gatewayFor(FakeConfig(), InMemorySecretStore(mapOf(Provider.GEMINI to "bad\u00e9key")))
        val e = expectFailure {
            gateway.send(Capability.STRUCTURING, Provider.GEMINI) { key ->
                Request.Builder().url(server.url("/")).header("x-goog-api-key", key).build()
            }
        }
        assertFalse(e.message.orEmpty().contains("bad"))
        assertFalse(e.cause?.message.orEmpty().contains("bad"))
        server.close()
    }

    @Test
    fun connectionFailureIsRetryableAndHidesUrl() = runTest {
        val server = newServer()
        val url = server.url("/x")
        server.close()
        val e = expectFailure {
            gatewayFor(FakeConfig()).send(Capability.STRUCTURING, Provider.OPENAI) { key ->
                Request.Builder().url(url).header("Authorization", "Bearer $key").build()
            }
        }
        assertTrue(e is AiException.Network)
        assertTrue(e.retryable)
        assertFalse(e.message.orEmpty().contains(TEST_KEY))
    }
}
