package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SecretStore

/**
 * The API keys of Learn. They sit in the same [SecretStore] as the keys of the other modules, under their own aliases
 * (`learn.key.<provider>`), so Learn never reads or overwrites a Notes key. The store is never backed up (see
 * `KeystoreSecretStore`). Implements [SecretStore] so the existing `CloudGateway` and `KeyTester` can use it as is.
 */
class LearnSecrets(private val store: SecretStore) : SecretStore {
    override fun get(provider: Provider): String? = store.getNamed(alias(provider))

    override fun set(provider: Provider, value: String) = store.setNamed(alias(provider), value)

    override fun clear(provider: Provider) = store.clearNamed(alias(provider))

    override fun getNamed(name: String): String? = store.getNamed(PREFIX + name)

    override fun setNamed(name: String, value: String) = store.setNamed(PREFIX + name, value)

    override fun clearNamed(name: String) = store.clearNamed(PREFIX + name)

    /**
     * "Copy keys from Notes": the one action that reads the Notes keys, run only when the user taps it (R25.2). Copies
     * every Notes key that exists, replacing a Learn key of the same provider. Returns how many keys were copied.
     */
    fun copyFrom(notes: SecretStore): Int {
        var copied = 0
        for (provider in Provider.entries) {
            val key = notes.get(provider)?.takeIf { it.isNotBlank() } ?: continue
            set(provider, key)
            copied++
        }
        return copied
    }

    companion object {
        const val PREFIX = "learn."

        fun alias(provider: Provider) = "${PREFIX}key.${provider.name.lowercase()}"
    }
}

/**
 * The [AiConfig] a Learn call gives to the existing `CloudGateway` and the provider adapters. It is built after
 * [LearnAiGate] allowed the call, for one step: [onDeviceOnly] is true when Learn must not reach the cloud, so the
 * gateway refuses as a second line of defence. It never reads the global switch or the settings of the other modules.
 */
class LearnAiConfig(
    override val onDeviceOnly: Boolean,
    private val provider: Provider,
    private val model: String,
    override val openRouterDenyDataCollection: Boolean = true,
) : AiConfig {
    override val speechLanguageTag: String? get() = null

    override fun mode(capability: Capability): ProcessingMode = ProcessingMode.CLOUD

    override fun provider(capability: Capability): Provider = provider

    override fun model(capability: Capability, provider: Provider): String = model
}
