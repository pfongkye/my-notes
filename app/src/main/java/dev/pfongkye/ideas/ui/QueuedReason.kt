package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider

/** Why a QUEUED capture is not moving, so the library can say something useful. */
enum class QueuedReason { ON_DEVICE_ONLY, ON_DEVICE_MODE, MISSING_KEY, WAITING }

fun queuedReason(config: AiConfig, hasKey: (Provider) -> Boolean): QueuedReason {
    if (config.onDeviceOnly) return QueuedReason.ON_DEVICE_ONLY
    val capabilities = Capability.entries
    if (capabilities.any { config.mode(it) != ProcessingMode.CLOUD }) return QueuedReason.ON_DEVICE_MODE
    if (capabilities.any { !hasKey(config.provider(it)) }) return QueuedReason.MISSING_KEY
    return QueuedReason.WAITING
}
