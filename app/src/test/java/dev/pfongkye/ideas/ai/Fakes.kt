package dev.pfongkye.ideas.ai

import okhttp3.OkHttpClient
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

const val TEST_KEY = "sk-test-secret-1234"

class FakeConfig(
    override var onDeviceOnly: Boolean = false,
    override var speechLanguageTag: String? = null,
    var modes: MutableMap<Capability, ProcessingMode> = mutableMapOf(),
    var providers: MutableMap<Capability, Provider> = mutableMapOf(),
    var models: MutableMap<Pair<Capability, Provider>, String> = mutableMapOf(),
    override var openRouterDenyDataCollection: Boolean = true,
) : AiConfig {
    override fun mode(capability: Capability) = modes[capability] ?: ProcessingMode.CLOUD

    override fun provider(capability: Capability) = providers[capability] ?: Provider.GEMINI

    override fun model(capability: Capability, provider: Provider) =
        models[capability to provider] ?: "model-${capability.name}-${provider.name}"
}

class FakePromptLoader : PromptLoader {
    override fun load(name: String) = Prompt(name, "PROMPT $name lang={{language}}")
}

fun newServer(vararg replies: MockResponse): MockWebServer = MockWebServer().apply {
    replies.forEach { enqueue(it) }
    start()
}

fun json(body: String, code: Int = 200): MockResponse =
    MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

fun gatewayFor(
    config: AiConfig,
    secrets: SecretStore = InMemorySecretStore(Provider.entries.associateWith { TEST_KEY }),
) = CloudGateway(OkHttpClient(), config, secrets)

const val DRAFT_JSON =
    """{"title":"Solar bench","summary":"A bench with a solar panel.","body_md":"- Charges phones\n- Lights at night","tags":["Solar","urban","solar"],"open_questions":["Cost?"]}"""
