package dev.pfongkye.ideas.expenses.bank

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BankConnectorTest {
    private val client = FakeEnableBankingClient()
    private val store = InMemoryBankConnectionStore()
    private val clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC)
    private val connector = BankConnector(client, store, clock) { "state-1" }

    @Test
    fun beginAsksForTheBankMaximumMinusTenMinutesAndStoresTheState() = runBlocking {
        connector.setApplicationId(" app-1 ")
        val url = connector.begin(client.banks.single())
        assertEquals("https://bank.example/login", url)
        assertEquals(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(15552000 - 600), client.lastValidUntil)
        assertEquals("state-1", store.load().pendingAuth?.state)
        assertEquals("app-1", store.load().applicationId)
    }

    @Test
    fun finishTradesTheCodeOnceAndKeepsMaskedAccounts() = runBlocking {
        connector.begin(client.banks.single())
        val result = connector.finish("https://localhost/callback?code=CODE&state=state-1")
        assertTrue(result is ConnectResult.Connected)
        assertEquals("CODE", client.lastCode)
        val c = store.load()
        assertEquals("sess-1", c.sessionId)
        assertNull(c.pendingAuth)
        assertEquals("**** 0123", c.accounts.single().maskedIban)
        assertEquals(Instant.parse("2026-01-01T00:00:00Z").plusSeconds(15552000 - 600).toEpochMilli(), c.consentExpiresAtMillis)
        // The same address again is refused: the state was used.
        assertEquals(ConnectResult.Invalid, connector.finish("https://localhost/callback?code=CODE&state=state-1"))
    }

    @Test
    fun aWrongStateNeverTradesTheCodeAndBurnsTheState() = runBlocking {
        connector.begin(client.banks.single())
        assertEquals(ConnectResult.Invalid, connector.finish("https://localhost/callback?code=EVIL&state=other"))
        assertNull(client.lastCode)
        assertNull(store.load().pendingAuth)
        assertFalse(store.load().connected)
    }

    @Test
    fun somethingThatIsNotTheCallbackKeepsTheLogin() = runBlocking {
        connector.begin(client.banks.single())
        assertEquals(ConnectResult.Invalid, connector.finish("hello"))
        assertNotNull(store.load().pendingAuth)
    }

    @Test
    fun aRefusalIsReportedWithoutASession() = runBlocking {
        connector.begin(client.banks.single())
        assertEquals(ConnectResult.Denied("access_denied"), connector.finish("https://localhost/callback?error=access_denied&state=state-1"))
        assertFalse(store.load().connected)
        assertNull(store.load().pendingAuth)
    }

    @Test
    fun disconnectDeletesTheSessionAndEverythingLocal() = runBlocking {
        connector.setApplicationId("app-1")
        connector.begin(client.banks.single())
        connector.finish("https://localhost/callback?code=CODE&state=state-1")
        connector.disconnect()
        assertEquals(listOf("sess-1"), client.deleted)
        assertEquals(BankConnection(), store.load())
    }

    @Test
    fun disconnectForgetsLocallyEvenWhenTheBankCannotBeReached() = runBlocking {
        connector.begin(client.banks.single())
        connector.finish("https://localhost/callback?code=CODE&state=state-1")
        client.failDelete = true
        connector.disconnect()
        assertEquals(BankConnection(), store.load())
    }

    @Test
    fun changingTheApplicationIdDropsTheOldSession() = runBlocking {
        connector.setApplicationId("a")
        connector.begin(client.banks.single())
        connector.finish("https://localhost/callback?code=CODE&state=state-1")
        connector.setApplicationId("b")
        assertFalse(store.load().connected)
        assertEquals("b", store.load().applicationId)
    }
}
