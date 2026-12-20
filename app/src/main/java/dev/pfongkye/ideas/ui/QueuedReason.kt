package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.data.MediaKind

/** Why a QUEUED capture is not moving, so the library can say something useful. */
enum class QueuedReason { ON_DEVICE_ONLY, ON_DEVICE_MODE, MISSING_KEY, WAITING }

/** The AI steps a capture with these media needs. Structuring always runs. */
fun requiredCapabilities(kinds: Collection<MediaKind>): Set<Capability> = buildSet {
    add(Capability.STRUCTURING)
    if (MediaKind.AUDIO in kinds) add(Capability.SPEECH_TO_TEXT)
    if (kinds.any { it == MediaKind.IMAGE || it == MediaKind.PDF }) add(Capability.IMAGE_READING)
}

/** Only the steps in [capabilities] are checked, so a voice note is not held up by the image-reading setting. */
fun queuedReason(
    config: AiConfig,
    capabilities: Set<Capability> = Capability.entries.toSet(),
    onDeviceReady: (Capability) -> Boolean = { true },
    hasKey: (Provider) -> Boolean,
): QueuedReason {
    if (config.onDeviceOnly) return QueuedReason.ON_DEVICE_ONLY
    // A step set to on-device waits for its model. It is never sent to the cloud instead.
    if (capabilities.any { config.mode(it) == ProcessingMode.ON_DEVICE && !onDeviceReady(it) }) return QueuedReason.ON_DEVICE_MODE
    if (capabilities.any { config.mode(it) == ProcessingMode.CLOUD && !hasKey(config.provider(it)) }) return QueuedReason.MISSING_KEY
    return QueuedReason.WAITING
}
