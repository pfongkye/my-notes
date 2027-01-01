package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.KeyTester
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SecretStore
import dev.pfongkye.ideas.ai.openrouter.ModelKind
import dev.pfongkye.ideas.ai.openrouter.ModelList
import dev.pfongkye.ideas.ai.openrouter.OPENROUTER_BASE_URL
import dev.pfongkye.ideas.ai.openrouter.OpenRouterModelList
import okhttp3.OkHttpClient
import java.io.File

/**
 * The two requests of the Learn settings that send no user content: the public OpenRouter model list and the key test.
 * Both are decided by [LearnAiGate.publicRequestBlock], so the module privacy value of the profile wins over the global
 * "Privacy: on-device only" switch in both directions (R26.2), and only for Learn. They never read the global setting
 * of the other modules, and a Learn request never goes through the gateway of Notes.
 *
 * The model list request is a keyless `GET /api/v1/models`. It carries no card, document, answer, name or any other
 * user content. The list is kept in [cacheDir], a file of Learn only (not shared with Notes, not backed up), so a saved
 * list keeps working offline whatever the privacy value is.
 */
class LearnModelAccess(
    private val gate: LearnAiGate,
    private val client: OkHttpClient,
    private val secrets: SecretStore,
    private val cacheDir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val baseUrl: String = OPENROUTER_BASE_URL,
) {
    private suspend fun gatewayFor(profileId: String): CloudGateway {
        val blocked = gate.publicRequestBlock(profileId) != null
        return CloudGateway(client, LearnAiConfig(onDeviceOnly = blocked, provider = Provider.OPENROUTER, model = ""), secrets)
    }

    /**
     * The OpenRouter text model list for [profileId]. Served from the Learn cache when it is fresh or when the request is
     * refused or fails. Throws `AiException.CloudBlocked` when Learn may not reach the cloud and no list is saved.
     */
    suspend fun load(profileId: String, refresh: Boolean = false): ModelList =
        OpenRouterModelList(gatewayFor(profileId), cacheDir, now, baseUrl).load(ModelKind.TEXT, refresh)

    /** The saved list without any request, or null. Used for the price line of the first-use dialog. */
    suspend fun cached(): ModelList? =
        OpenRouterModelList(CloudGateway(client, LearnAiConfig(true, Provider.OPENROUTER, ""), secrets), cacheDir, now, baseUrl).cached(ModelKind.TEXT)

    /** The key check of [provider] with the Learn key, under the same rule. Blocked means nothing was sent. */
    suspend fun testKey(profileId: String, provider: Provider): KeyTestResult =
        KeyTester(gatewayFor(profileId), openRouterBase = baseUrl).test(provider)
}
