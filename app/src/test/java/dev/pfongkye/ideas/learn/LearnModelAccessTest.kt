package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openrouter.ModelKind
import dev.pfongkye.ideas.ai.openrouter.OpenRouterModelList
import dev.pfongkye.ideas.learn.profile.ContentLanguage
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnBlock
import dev.pfongkye.ideas.learn.settings.LearnModelAccess
import dev.pfongkye.ideas.learn.settings.LearnSecrets
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * The model list and the key test of Learn follow the module privacy value of the profile (R26.2), with a fake network.
 * Real OpenRouter is never called: the client answers from an interceptor.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LearnModelAccessTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var fx: LearnFixture
    private var global = false
    private var offline = false
    private val sent = mutableListOf<Request>()
    private lateinit var notesStore: InMemorySecretStore
    private lateinit var learnSecrets: LearnSecrets
    private lateinit var access: LearnModelAccess
    private lateinit var learnCache: File
    private lateinit var notesCache: File

    private val listJson = """{"data":[{"id":"vendor/alpha","name":"Alpha","context_length":1000,
        "architecture":{"input_modalities":["text"],"output_modalities":["text"]},"pricing":{"prompt":"0.000001","completion":"0.000002"}}]}"""

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        sent += chain.request()
        if (offline) throw IOException("offline")
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body((if (chain.request().url.encodedPath.endsWith("/models")) listJson else "{}").toResponseBody()).build()
    }.build()

    @Before
    fun setUp() {
        fx = LearnFixture()
        notesStore = InMemorySecretStore(mapOf(Provider.OPENROUTER to "notes-key"))
        learnSecrets = LearnSecrets(notesStore)
        learnSecrets.set(Provider.OPENROUTER, "learn-key")
        learnCache = File(tmp.root, "learn-openrouter")
        notesCache = File(tmp.root, "openrouter")
        access = LearnModelAccess(LearnAiGate(fx.settings, { global }, { learnSecrets.has(it) }), client, learnSecrets, learnCache)
    }

    @After
    fun tearDown() = fx.close()

    private suspend fun profile(kind: LearnerKind = LearnerKind.ADULT) = fx.profiles.create("Ana", kind, "", ContentLanguage.EN)!!.id

    /** Sets the module value. Allow cloud with the global switch on needs the confirmation, as in the app. */
    private suspend fun setPrivacy(id: String, value: ModulePrivacy, globalSwitch: Boolean) {
        global = globalSwitch
        fx.settings.setPrivacy(id, value, globalSwitch, confirmed = true)
    }

    private fun modelRequests() = sent.count { it.url.encodedPath.endsWith("/models") }

    /** Every module value against both states of the global switch: list fetch and key test. */
    @Test
    fun theModuleValueDecidesTheFetchAndTheKeyTestForEveryGlobalState() = runBlocking {
        // value, global switch, fetch allowed
        val cases = listOf(
            Triple(ModulePrivacy.FOLLOW, false, true),
            Triple(ModulePrivacy.FOLLOW, true, false),
            Triple(ModulePrivacy.ON_DEVICE_ONLY, false, false),
            Triple(ModulePrivacy.ON_DEVICE_ONLY, true, false),
            Triple(ModulePrivacy.ALLOW_CLOUD, false, true),
            Triple(ModulePrivacy.ALLOW_CLOUD, true, true),
        )
        for ((value, globalSwitch, allowed) in cases) {
            val id = profile()
            setPrivacy(id, value, globalSwitch)
            learnCache.deleteRecursively()
            sent.clear()
            val label = "$value global=$globalSwitch"
            if (allowed) {
                assertEquals(label, listOf("vendor/alpha"), access.load(id).models.map { it.id })
                assertEquals(label, 1, modelRequests())
                assertEquals(label, KeyTestResult.Valid, access.testKey(id, Provider.OPENROUTER))
            } else {
                try {
                    access.load(id)
                    fail("fetch should be blocked: $label")
                } catch (_: AiException.CloudBlocked) {
                }
                assertEquals(label, KeyTestResult.Blocked, access.testKey(id, Provider.OPENROUTER))
                assertTrue("nothing must be sent: $label", sent.isEmpty())
            }
        }
    }

    @Test
    fun allowCloudWorksWhileTheGlobalSwitchIsOnAndNoListIsCached() = runBlocking {
        val id = profile()
        setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalSwitch = true)
        assertEquals(1, access.load(id).models.size)
        assertTrue(File(learnCache, ModelKind.TEXT.fileName).exists())
    }

    @Test
    fun allowCloudWithoutTheConfirmationStaysBlockedWhileTheGlobalSwitchIsOn() = runBlocking {
        val id = profile()
        global = true
        // Not confirmed: the store refuses the value, so the profile keeps Follow and the global switch blocks.
        fx.settings.setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, true, confirmed = false)
        try {
            access.load(id)
            fail()
        } catch (_: AiException.CloudBlocked) {
        }
        assertTrue(sent.isEmpty())
        assertEquals(LearnBlock.GLOBAL_SWITCH, LearnAiGate(fx.settings, { global }, { true }).publicRequestBlock(id))
    }

    @Test
    fun onDeviceOnlyBlocksTheFetchEvenWhenTheGlobalSwitchIsOff() = runBlocking {
        val id = profile(LearnerKind.CHILD)
        global = false
        assertEquals(ModulePrivacy.ON_DEVICE_ONLY, fx.settings.load(id)!!.privacy)
        try {
            access.load(id)
            fail()
        } catch (_: AiException.CloudBlocked) {
        }
        assertTrue(sent.isEmpty())
    }

    @Test
    fun followTracksTheGlobalSwitch() = runBlocking {
        val id = profile()
        global = false
        assertEquals(1, access.load(id).models.size)
        global = true
        learnCache.deleteRecursively()
        sent.clear()
        try {
            access.load(id)
            fail()
        } catch (_: AiException.CloudBlocked) {
        }
        assertTrue(sent.isEmpty())
        global = false
        assertEquals(1, access.load(id).models.size)
    }

    @Test
    fun aSavedListKeepsWorkingOfflineAndWhenBlocked() = runBlocking {
        val id = profile()
        setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalSwitch = true)
        access.load(id)
        // Offline, explicit refresh: the saved copy is served with a refresh error.
        offline = true
        val offlineList = access.load(id, refresh = true)
        assertTrue(offlineList.fromCache)
        assertNotNull(offlineList.refreshError)
        assertEquals(listOf("vendor/alpha"), offlineList.models.map { it.id })
        offline = false
        // Blocked by the module: the saved copy still shows, and nothing is sent.
        setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, globalSwitch = false)
        sent.clear()
        val blockedList = access.load(id, refresh = true)
        assertEquals(listOf("vendor/alpha"), blockedList.models.map { it.id })
        assertTrue(blockedList.fromCache)
        assertTrue(sent.isEmpty())
        assertEquals(listOf("vendor/alpha"), access.cached()!!.models.map { it.id })
    }

    @Test
    fun theListRequestCarriesNoUserContentAndNoKey() = runBlocking {
        val id = profile()
        setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalSwitch = true)
        access.load(id)
        val request = sent.single()
        assertEquals("GET", request.method)
        assertNull(request.body)
        assertNull(request.header("Authorization"))
        assertEquals(null, request.url.encodedQuery)
        assertFalse(request.url.toString().contains("Ana"))
    }

    @Test
    fun theTestKeySendsTheLearnKeyNotTheNotesKey() = runBlocking {
        val id = profile()
        access.testKey(id, Provider.OPENROUTER)
        assertEquals("Bearer learn-key", sent.single().header("Authorization"))
        assertEquals("notes-key", notesStore.get(Provider.OPENROUTER))
    }

    @Test
    fun theLearnCacheIsSeparateFromNotesAndSurvivesSwitchingTheValue() = runBlocking {
        val id = profile()
        setPrivacy(id, ModulePrivacy.FOLLOW, globalSwitch = false)
        access.load(id)
        assertTrue(File(learnCache, ModelKind.TEXT.fileName).exists())
        assertFalse(notesCache.exists())
        for (value in ModulePrivacy.entries) {
            setPrivacy(id, value, globalSwitch = true)
            assertEquals(value.name, listOf("vendor/alpha"), access.cached()!!.models.map { it.id })
        }
        setPrivacy(id, ModulePrivacy.FOLLOW, globalSwitch = false)
        assertEquals(1, access.cached()!!.models.size)
    }

    @Test
    fun aNotesListIsNotReadByLearn() = runBlocking {
        // Notes caches its list in its own directory. Learn sees an empty cache until it fetches its own.
        val notes = OpenRouterModelList(
            CloudGateway(client, FakeNotesConfig(false), InMemorySecretStore()), notesCache,
        )
        notes.load(ModelKind.TEXT)
        assertTrue(File(notesCache, ModelKind.TEXT.fileName).exists())
        assertNull(access.cached())
    }

    @Test
    fun theNotesGatewayStillFollowsOnlyTheGlobalSwitch() = runBlocking {
        // Learn allows cloud, but the Notes list fetch (global switch on) is still refused and the reverse holds too.
        val id = profile()
        setPrivacy(id, ModulePrivacy.ALLOW_CLOUD, globalSwitch = true)
        val notesBlocked = OpenRouterModelList(CloudGateway(client, FakeNotesConfig(true), InMemorySecretStore()), File(tmp.root, "n1"))
        try {
            notesBlocked.load(ModelKind.TEXT)
            fail()
        } catch (_: AiException.CloudBlocked) {
        }
        assertTrue(sent.isEmpty())
        // Learn on-device only while the Notes switch is off: Notes still fetches.
        setPrivacy(id, ModulePrivacy.ON_DEVICE_ONLY, globalSwitch = false)
        val notesOpen = OpenRouterModelList(CloudGateway(client, FakeNotesConfig(false), InMemorySecretStore()), File(tmp.root, "n2"))
        assertEquals(1, notesOpen.load(ModelKind.TEXT).models.size)
    }

    @Test
    fun anUnknownProfileIsBlocked() = runBlocking {
        try {
            access.load("nobody")
            fail()
        } catch (_: AiException.CloudBlocked) {
        }
        assertEquals(KeyTestResult.Blocked, access.testKey("nobody", Provider.OPENROUTER))
        assertTrue(sent.isEmpty())
    }

    private class FakeNotesConfig(override val onDeviceOnly: Boolean) : AiConfig {
        override val speechLanguageTag: String? = null
        override fun mode(capability: Capability) = ProcessingMode.CLOUD
        override fun provider(capability: Capability) = Provider.OPENROUTER
        override fun model(capability: Capability, provider: Provider) = "m"
    }
}
