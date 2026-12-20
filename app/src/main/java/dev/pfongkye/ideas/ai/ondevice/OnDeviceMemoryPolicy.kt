package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.LowMemoryReason

/** What the policy knows about one installed model. [benchmark] is its last benchmark on this device, if any. */
data class ModelMemoryProfile(
    val path: String,
    val name: String,
    val fileBytes: Long,
    val minRamGb: Int?,
    val benchmark: BenchmarkResult?,
    /** True when the model can be chosen for image reading, so it can be suggested in that setting. */
    val readsImages: Boolean,
)

/** What the device reports about memory right now. */
data class MemorySnapshot(val totalBytes: Long, val availableBytes: Long, val lowMemory: Boolean)

sealed interface MemoryDecision {
    data object Fits : MemoryDecision

    data class Refused(val reason: LowMemoryReason, val availableBytes: Long, val neededBytes: Long) : MemoryDecision
}

/**
 * Decides whether a model may be loaded. The old rule asked `availMem >= file + 256 MiB`. It refused models
 * that run: on a phone with 7.5 GB, Gemma 4 E4B (3.4 GB file) benchmarked with a 3.9 GB peak and E2B (2.4 GB)
 * with 2.2 GB, yet the rule wanted about 3.65 and 2.65 GB free. `availMem` only counts free and easily
 * reclaimable memory, and Android evicts cached apps when a process asks for more, so it understates what a
 * load can get. The rules, in order:
 *
 * 1. A model that has no successful benchmark here and a `minRamGb` above the phone's total memory (with the
 *    usual tolerance of [DeviceInfo.lacksRam]) is refused for good.
 * 2. A load that was started and never finished (the app was killed, see [LoadMarker]) is refused while the free
 *    memory is below what the model needs, so the app does not kill itself in a loop.
 * 3. The system's own `lowMemory` flag refuses, whatever the benchmark said.
 * 4. Free memory far below the need ([FAR_BELOW]) refuses.
 *
 * The need is the peak memory of a successful benchmark, else the file size, which is close to what the two
 * measured models used. A free-memory figure between [FAR_BELOW] of the need and the need is not trusted
 * because it counts cached apps as used.
 */
object OnDeviceMemoryPolicy {
    const val FAR_BELOW = 0.5

    fun neededBytes(profile: ModelMemoryProfile): Long {
        val peak = profile.benchmark?.takeIf { it.succeeded }?.let { maxOf(it.peakNativeHeapBytes, it.peakPssBytes) } ?: 0
        return if (peak > 0) peak else profile.fileBytes
    }

    fun check(profile: ModelMemoryProfile, memory: MemorySnapshot, loadWasInterrupted: Boolean): MemoryDecision {
        val needed = neededBytes(profile)
        if (DeviceInfo.lacksRam(memory.totalBytes, profile.minRamGb, profile.benchmark.succeeded)) {
            return MemoryDecision.Refused(LowMemoryReason.DEVICE_TOO_SMALL, memory.totalBytes, profile.minRamGb!! * DeviceInfo.GIB)
        }
        if (loadWasInterrupted && memory.availableBytes < needed) {
            return MemoryDecision.Refused(LowMemoryReason.LOAD_INTERRUPTED, memory.availableBytes, needed)
        }
        if (memory.lowMemory || memory.availableBytes < needed * FAR_BELOW) {
            return MemoryDecision.Refused(LowMemoryReason.LOW_FREE_MEMORY, memory.availableBytes, needed)
        }
        return MemoryDecision.Fits
    }

    /** The smallest installed image model that is smaller than [chosen] and would be allowed to load. */
    fun fittingAlternative(
        chosen: ModelMemoryProfile,
        installed: List<ModelMemoryProfile>,
        memory: MemorySnapshot,
        interruptedPath: String?,
    ): ModelMemoryProfile? = installed
        .filter { it.readsImages && it.path != chosen.path && it.fileBytes < chosen.fileBytes }
        .filter { check(it, memory, loadWasInterrupted = it.path == interruptedPath) == MemoryDecision.Fits }
        .minByOrNull { it.fileBytes }
}
