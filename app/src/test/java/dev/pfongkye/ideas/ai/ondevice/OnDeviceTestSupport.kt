package dev.pfongkye.ideas.ai.ondevice

import java.io.File
import java.nio.file.Files

fun tempDir(): File = Files.createTempDirectory("models-test").toFile()

fun testModel(
    id: String = "test-model",
    sha256: String? = null,
    approxSizeBytes: Long? = null,
    url: String = "https://example.com/m.bin",
) = CatalogueModel(
    id = id,
    displayName = "Test $id",
    task = ModelTask.TEXT_IMAGE,
    runtime = ModelRuntime.LITERT_LM,
    url = url,
    fileName = "m.bin",
    sha256 = sha256,
    approxSizeBytes = approxSizeBytes,
    licenseName = "MIT",
    licenseUrl = "https://example.com/license",
    benchmarkSupported = true,
)

class FakeModelPrefs : ModelPrefs {
    override var allowMobileData = false
    private val accepted = mutableSetOf<String>()
    private val benchmarks = mutableMapOf<String, String>()

    override fun licenseAccepted(modelId: String) = modelId in accepted

    override fun setLicenseAccepted(modelId: String, accepted: Boolean) {
        if (accepted) this.accepted += modelId else this.accepted -= modelId
    }

    override fun lastBenchmarkJson(modelId: String) = benchmarks[modelId]

    override fun setLastBenchmarkJson(modelId: String, json: String?) {
        if (json == null) benchmarks.remove(modelId) else benchmarks[modelId] = json
    }
}

fun speechRuntime(
    probe: DeviceProbe = FakeDeviceProbe(),
    factory: SpeechEngineFactory = SpeechEngineFactory { _, _ -> error("no speech engine in this test") },
) = OnDeviceSpeechRuntime(factory, tempDir(), probe)

class FakeDeviceProbe(
    override val totalRamBytes: Long = 8L * DeviceInfo.GIB,
    override val availableRamBytes: Long = 4L * DeviceInfo.GIB,
    override var thermalStatus: Int = 0,
    override var nativeHeapBytes: Long = 100,
    override var processPssBytes: Long = 200,
    private val freeStorage: Long = 100L * DeviceInfo.GIB,
) : DeviceProbe {
    override fun freeStorageBytes(path: File) = freeStorage
}
