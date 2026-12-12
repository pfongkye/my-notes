package dev.pfongkye.ideas.ai

enum class ProcessingMode { CLOUD, ON_DEVICE }

/** Read-only view of the AI settings. An interface so JVM tests can fake it. */
interface AiConfig {
    /** The "Privacy: on-device only" switch. When true, nothing is sent to the cloud. */
    val onDeviceOnly: Boolean

    /** BCP-47 tag of the speech language, or null to let the provider detect it. */
    val speechLanguageTag: String?

    fun mode(capability: Capability): ProcessingMode

    fun provider(capability: Capability): Provider

    fun model(capability: Capability, provider: Provider): String
}
