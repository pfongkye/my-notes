package dev.pfongkye.ideas.learn

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.InMemorySecretStore
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.CloudBlockReason
import dev.pfongkye.ideas.learn.settings.LearnPrivacy
import dev.pfongkye.ideas.learn.settings.ModulePrivacy
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LearnPrivacyTest {
    private fun no(reason: CloudBlockReason) = CloudAllowed.No(reason)

    @Test
    fun followUsesTheGlobalSwitch() {
        assertEquals(CloudAllowed.Yes, LearnPrivacy.resolve(ModulePrivacy.FOLLOW, globalOnDeviceOnly = false))
        assertEquals(no(CloudBlockReason.GLOBAL_SWITCH), LearnPrivacy.resolve(ModulePrivacy.FOLLOW, globalOnDeviceOnly = true))
    }

    @Test
    fun onDeviceOnlyBlocksCloudEvenWhenTheGlobalSwitchIsOff() {
        assertEquals(no(CloudBlockReason.MODULE_ON_DEVICE_ONLY), LearnPrivacy.resolve(ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = false))
        assertEquals(no(CloudBlockReason.MODULE_ON_DEVICE_ONLY), LearnPrivacy.resolve(ModulePrivacy.ON_DEVICE_ONLY, globalOnDeviceOnly = true))
        assertEquals(no(CloudBlockReason.MODULE_ON_DEVICE_ONLY), LearnPrivacy.resolve(ModulePrivacy.ON_DEVICE_ONLY, true, cloudConfirmed = true))
    }

    @Test
    fun allowCloudPermitsCloudWhenTheGlobalSwitchIsOff() {
        assertEquals(CloudAllowed.Yes, LearnPrivacy.resolve(ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = false))
    }

    @Test
    fun allowCloudOverridesTheGlobalSwitchOnlyAfterConfirmation() {
        assertEquals(no(CloudBlockReason.NEEDS_CONFIRMATION), LearnPrivacy.resolve(ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = true))
        assertEquals(CloudAllowed.Yes, LearnPrivacy.resolve(ModulePrivacy.ALLOW_CLOUD, globalOnDeviceOnly = true, cloudConfirmed = true))
    }

    @Test
    fun defaultsByKind() {
        assertEquals(ModulePrivacy.FOLLOW, ModulePrivacy.defaultFor(LearnerKind.ADULT))
        assertEquals(ModulePrivacy.ON_DEVICE_ONLY, ModulePrivacy.defaultFor(LearnerKind.CHILD))
    }

    private class FakeConfig(override var onDeviceOnly: Boolean) : AiConfig {
        override val speechLanguageTag: String? = null
        override fun mode(capability: Capability) = ProcessingMode.CLOUD
        override fun provider(capability: Capability) = Provider.OPENROUTER
        override fun model(capability: Capability, provider: Provider) = "m"
    }

    private var requests = 0
    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        requests++
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
    }.build()

    private fun notesGateway(config: AiConfig) =
        CloudGateway(client, config, InMemorySecretStore(mapOf(Provider.OPENROUTER to "key")))

    private fun send(gateway: CloudGateway) = runBlocking {
        gateway.send(Capability.STRUCTURING, Provider.OPENROUTER) { Request.Builder().url("https://example.test/").build() }
    }

    /** R26.3: a Learn value never changes what Notes, Forms and Expenses do. Their gateway reads only the global switch. */
    @Test
    fun learnValueDoesNotAffectNonLearnCalls() {
        // Learn says Allow cloud (confirmed) while the global switch is on: Learn may go, the other modules still may not.
        assertEquals(CloudAllowed.Yes, LearnPrivacy.resolve(ModulePrivacy.ALLOW_CLOUD, true, cloudConfirmed = true))
        try {
            send(notesGateway(FakeConfig(onDeviceOnly = true)))
            fail("the global switch must still block the other modules")
        } catch (_: AiException.CloudBlocked) {
        }
        assertEquals(0, requests)
        // Learn says On-device only while the global switch is off: the other modules still reach the cloud.
        assertFalse(LearnPrivacy.resolve(ModulePrivacy.ON_DEVICE_ONLY, false).allowed)
        assertEquals(200, send(notesGateway(FakeConfig(onDeviceOnly = false))).code)
        assertEquals(1, requests)
    }

    @Test
    fun allowedFlagMatchesTheVariant() {
        assertTrue(CloudAllowed.Yes.allowed)
        assertFalse(no(CloudBlockReason.GLOBAL_SWITCH).allowed)
    }
}
