package dev.pfongkye.ideas.ai

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyTesterTest {
    private fun tester(server: MockWebServer, config: AiConfig = FakeConfig(), secrets: SecretStore = InMemorySecretStore(Provider.entries.associateWith { TEST_KEY })): KeyTester {
        val base = server.url("/").toString()
        return KeyTester(gatewayFor(config, secrets), base, base, base)
    }

    @Test
    fun openRouter_callsTheKeyEndpoint() = runTest {
        val server = newServer(json("""{"data":{"label":"sk-or-v1-abc...xyz","limit":null,"is_free_tier":false}}"""))
        assertEquals(KeyTestResult.Valid, tester(server).test(Provider.OPENROUTER))
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/v1/key", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        server.close()
    }

    @Test
    fun openAi_listsModels() = runTest {
        val server = newServer(json("""{"object":"list","data":[]}"""))
        assertEquals(KeyTestResult.Valid, tester(server).test(Provider.OPENAI))
        val request = server.takeRequest()
        assertEquals("/v1/models", request.url.encodedPath)
        assertEquals("Bearer $TEST_KEY", request.headers["Authorization"])
        server.close()
    }

    @Test
    fun gemini_listsModelsWithTheKeyInAHeaderNotTheUrl() = runTest {
        val server = newServer(json("""{"models":[]}"""))
        assertEquals(KeyTestResult.Valid, tester(server).test(Provider.GEMINI))
        val request = server.takeRequest()
        assertEquals("/v1beta/models", request.url.encodedPath)
        assertEquals(TEST_KEY, request.headers["x-goog-api-key"])
        assertFalse(request.url.toString().contains(TEST_KEY))
        server.close()
    }

    @Test
    fun rejectedKeysMapToRejected() = runTest {
        for (provider in Provider.entries) {
            val server = newServer(json("""{"error":"no"}""", code = 401))
            assertEquals(KeyTestResult.Rejected(401), tester(server).test(provider))
            server.close()
        }
        val gemini = newServer(json("""{"error":{"status":"INVALID_ARGUMENT","message":"API key not valid"}}""", code = 400))
        assertEquals(KeyTestResult.Rejected(400), tester(gemini).test(Provider.GEMINI))
        gemini.close()
        val openAi400 = newServer(json("{}", code = 400))
        assertEquals(KeyTestResult.ProviderProblem(400), tester(openAi400).test(Provider.OPENAI))
        openAi400.close()
    }

    @Test
    fun rateLimitAndServerErrorsAreProviderProblemsNotBadKeys() = runTest {
        val server = newServer(json("{}", code = 429), json("{}", code = 503))
        assertEquals(KeyTestResult.ProviderProblem(429), tester(server).test(Provider.OPENROUTER))
        assertEquals(KeyTestResult.ProviderProblem(503), tester(server).test(Provider.OPENROUTER))
        server.close()
    }

    @Test
    fun noKey_noRequest() = runTest {
        val server = newServer(json("{}"))
        for (provider in Provider.entries) {
            assertEquals(KeyTestResult.NoKey, tester(server, secrets = InMemorySecretStore()).test(provider))
        }
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun privacySwitchBlocksTheTestWithoutARequest() = runTest {
        val server = newServer(json("{}"))
        for (provider in Provider.entries) {
            assertEquals(KeyTestResult.Blocked, tester(server, FakeConfig(onDeviceOnly = true)).test(provider))
        }
        assertEquals(0, server.requestCount)
        server.close()
    }

    @Test
    fun stepModesDoNotBlockTheTest() = runTest {
        val server = newServer(json("{}"))
        val config = FakeConfig(modes = Capability.entries.associateWith { ProcessingMode.ON_DEVICE }.toMutableMap())
        assertEquals(KeyTestResult.Valid, tester(server, config).test(Provider.OPENAI))
        server.close()
    }

    @Test
    fun unreachableProviderMapsToOffline() = runTest {
        val server = newServer()
        val tester = tester(server)
        server.close()
        assertEquals(KeyTestResult.Offline, tester.test(Provider.OPENROUTER))
    }

    @Test
    fun resultsAndErrorsNeverHoldTheKey() = runTest {
        val server = newServer(json("""{"error":"bad $TEST_KEY"}""", code = 401))
        val result = tester(server).test(Provider.OPENAI)
        assertFalse(result.toString().contains(TEST_KEY))
        assertTrue(result is KeyTestResult.Rejected)
        server.close()
    }
}
