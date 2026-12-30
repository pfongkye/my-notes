package dev.pfongkye.ideas.expenses.bank

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.pfongkye.ideas.data.IdeasDatabase
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class FakeBankKeys(var present: Boolean = false) : BankKeys {
    var deleted = false

    override fun hasKey() = present

    override fun ensureKey(): String {
        present = true
        return certificate()!!
    }

    override fun certificate() = if (present) "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----\n" else null

    override fun deleteKey() {
        present = false
        deleted = true
    }
}

class FakeSchedule : BankSyncSchedule {
    val scheduled = mutableListOf<Int>()
    var cancelled = 0

    override fun schedule(perDay: Int) {
        scheduled += perDay
    }

    override fun cancel() {
        cancelled++
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BankSyncControllerTest {
    private lateinit var db: IdeasDatabase
    private val fake = FakeEnableBankingClient()
    private val store = InMemoryBankConnectionStore()
    private val keys = FakeBankKeys()
    private val schedule = FakeSchedule()
    private val settings = InMemoryBankSyncSettings()
    private val now = Instant.parse("2026-03-14T10:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private var client: EnableBankingClient = fake
    private lateinit var controller: BankSyncController

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), IdeasDatabase::class.java).allowMainThreadQueries().build()
        controller = BankSyncController(store, keys, settings, schedule, db.bankDao(), clock) { client }
    }

    @After
    fun tearDown() = db.close()

    private fun ready() {
        controller.generateKey()
        controller.setApplicationId("app-1")
    }

    private fun connected(expiresInDays: Long = 60) = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        val state = store.load().pendingAuth!!.state
        controller.finishLogin("https://localhost/callback?code=C&state=$state")
        store.save(store.load().copy(consentExpiresAtMillis = now.toEpochMilli() + expiresInDays * 86_400_000L))
        controller.refresh()
    }

    @Test
    fun generatingTheKeyShowsTheCertificate() {
        controller.refresh()
        assertFalse(controller.state.value.hasKey)
        controller.generateKey()
        assertTrue(controller.state.value.hasKey)
        assertTrue(controller.state.value.certificate!!.startsWith("-----BEGIN CERTIFICATE-----"))
    }

    @Test
    fun loadingBanksNeedsTheKeyAndTheApplicationId() = runBlocking {
        controller.loadBanks()
        assertEquals(BankMessage.Failed(BankFailure.NO_APPLICATION_ID), controller.state.value.message)
        controller.setApplicationId("app-1")
        controller.loadBanks()
        assertEquals(BankMessage.Failed(BankFailure.NO_KEY), controller.state.value.message)
        controller.generateKey()
        controller.loadBanks()
        assertNull(controller.state.value.message)
        assertEquals(listOf("Caisse d'Epargne"), controller.state.value.banks?.map { it.name })
        assertFalse(controller.state.value.busy)
    }

    @Test
    fun connectGivesTheLoginPageAndAFullAddressFinishesIt() = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        assertEquals("https://bank.example/login", controller.state.value.loginUrl)
        assertTrue(controller.state.value.awaitingRedirect)
        val state = fake.lastState!!
        controller.finishLogin("https://localhost/callback?code=CODE1&state=$state")
        assertEquals(BankMessage.Connected(1), controller.state.value.message)
        assertEquals("CODE1", fake.lastCode)
        assertTrue(controller.state.value.connected)
        assertNull(controller.state.value.loginUrl)
        assertFalse(controller.state.value.awaitingRedirect)
        assertEquals("**** 0123", controller.state.value.accounts.single().maskedIban)
    }

    @Test
    fun aPastedCodeAloneFinishesTheLoginWithTheStoredState() = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        controller.finishLogin("  abc-123-def  ")
        assertEquals("abc-123-def", fake.lastCode)
        assertEquals(BankMessage.Connected(1), controller.state.value.message)
    }

    @Test
    fun aPastedAddressWithAnotherStateIsRefusedAndTradesNothing() = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        controller.finishLogin("https://localhost/callback?code=EVIL&state=not-mine")
        assertEquals(BankMessage.InvalidAddress, controller.state.value.message)
        assertNull(fake.lastCode)
        assertFalse(controller.state.value.connected)
        assertFalse(controller.state.value.awaitingRedirect)
    }

    @Test
    fun aDeniedLoginIsReported() = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        controller.finishLogin("https://localhost/callback?error=access_denied&state=${fake.lastState}")
        assertEquals(BankMessage.Denied, controller.state.value.message)
        assertFalse(controller.state.value.connected)
    }

    @Test
    fun cancellingTheLoginForgetsItsState() = runBlocking {
        ready()
        controller.connect(fake.banks.single())
        controller.cancelLogin()
        assertFalse(controller.state.value.awaitingRedirect)
        controller.finishLogin("https://localhost/callback?code=C&state=${fake.lastState}")
        assertEquals(BankMessage.InvalidAddress, controller.state.value.message)
    }

    @Test
    fun typedErrorsBecomeFailureMessages() = runBlocking {
        ready()
        for ((error, expected) in listOf(
            BankException.Unauthorized(401) to BankFailure.UNAUTHORIZED,
            BankException.RateLimited() to BankFailure.RATE_LIMITED,
            BankException.Network(java.io.IOException()) to BankFailure.NETWORK,
            BankException.Http(500) to BankFailure.SERVER,
            BankException.InvalidReply() to BankFailure.INVALID_REPLY,
            BankException.ConsentExpired() to BankFailure.CONSENT_EXPIRED,
        )) {
            client = object : EnableBankingClient by fake {
                override suspend fun aspsps(country: String): List<Aspsp> = throw error
            }
            controller.loadBanks()
            assertEquals(BankMessage.Failed(expected), controller.state.value.message)
            assertFalse(controller.state.value.busy)
        }
    }

    @Test
    fun consentStatusWarnsInTheLastSevenDays() {
        connected(expiresInDays = 60)
        assertEquals(ConsentStatus.ACTIVE, controller.state.value.consent)
        connected(expiresInDays = 6)
        assertEquals(ConsentStatus.EXPIRING_SOON, controller.state.value.consent)
        store.save(store.load().copy(consentExpiresAtMillis = now.toEpochMilli() - 1))
        controller.refresh()
        assertEquals(ConsentStatus.EXPIRED, controller.state.value.consent)
    }

    @Test
    fun syncNowFillsTheDraftsAndSaysHowMany() = runBlocking {
        connected()
        fake.transactionsByUid["uid-1"] = listOf(dto(id = "t1", creditor = "CARREFOUR"), dto(id = "t2", amount = "5.00", creditor = "BOULANGERIE"))
        controller.syncNow()
        val message = controller.state.value.message as BankMessage.Synced
        assertEquals(2, message.created)
        assertEquals(2, db.bankDao().drafts().size)
        assertEquals(now.toEpochMilli(), controller.state.value.lastSyncAt)
    }

    @Test
    fun syncNowWithAnEndedConsentAsksToReconnect() = runBlocking {
        connected()
        store.save(store.load().copy(consentExpiresAtMillis = now.toEpochMilli() - 1))
        controller.syncNow()
        assertEquals(BankMessage.Failed(BankFailure.CONSENT_EXPIRED), controller.state.value.message)
    }

    @Test
    fun reconnectStartsALoginAtTheSameBank() = runBlocking {
        connected()
        controller.reconnect()
        assertEquals("https://bank.example/login", controller.state.value.loginUrl)
        assertEquals("Caisse d'Epargne", store.load().pendingAuth?.aspspName)
    }

    @Test
    fun periodicSyncNeedsAConnectionAndFollowsTheFrequency() {
        controller.setPeriodic(true)
        assertFalse(controller.state.value.periodic)
        assertTrue(schedule.scheduled.isEmpty())
        connected()
        controller.setPeriodic(true)
        assertTrue(controller.state.value.periodic)
        assertEquals(listOf(1), schedule.scheduled)
        controller.setPerDay(3)
        assertEquals(listOf(1, 3), schedule.scheduled)
        controller.setPerDay(9)
        assertEquals(BankSyncPolicy.MAX_PER_DAY, controller.state.value.perDay)
        val before = schedule.cancelled
        controller.setPeriodic(false)
        assertEquals(before + 1, schedule.cancelled)
        controller.setPerDay(2)
        assertEquals(2, controller.state.value.perDay)
        assertEquals(3, schedule.scheduled.size)
    }

    @Test
    fun disconnectEndsTheSessionAndAlwaysForgetsEverythingLocally() = runBlocking {
        connected()
        controller.setPeriodic(true)
        fake.failDelete = true
        controller.disconnect()
        assertFalse(store.load().connected)
        assertEquals("", store.load().applicationId)
        assertFalse(controller.state.value.connected)
        assertFalse(controller.state.value.periodic)
        assertEquals(BankMessage.Disconnected, controller.state.value.message)
        assertTrue(schedule.cancelled >= 1)
        assertFalse(settings.periodic)
        // The key stays unless asked, so reconnecting later needs no new certificate upload.
        assertTrue(keys.hasKey())
        controller.disconnect(deleteKey = true)
        assertFalse(keys.hasKey())
        assertNull(controller.state.value.message)
    }

    @Test
    fun disconnectDeletesTheSessionAtTheBank() = runBlocking {
        connected()
        controller.disconnect()
        assertEquals(listOf("sess-1"), fake.deleted)
    }

    @Test
    fun theStateHoldsNoSessionOrFullIban() {
        connected()
        val text = controller.state.value.toString()
        assertFalse(text.contains("sess-1"))
        assertFalse(text.contains("7612345678901234567890123"))
    }

    @Test
    fun bankSearchIgnoresAccentsCaseAndPunctuation() {
        val banks = listOf(Aspsp("Caisse d'Épargne Île-de-France", "FR"), Aspsp("Crédit Agricole", "FR"), Aspsp("BNP Paribas", "FR"))
        assertEquals(listOf("Caisse d'Épargne Île-de-France"), BankSyncController.filter(banks, BankSyncController.DEFAULT_BANK_QUERY).map { it.name })
        assertEquals(listOf("Crédit Agricole"), BankSyncController.filter(banks, "CREDIT agri").map { it.name })
        assertEquals(3, BankSyncController.filter(banks, "  ").size)
        assertTrue(BankSyncController.filter(banks, "boursorama").isEmpty())
    }
}
