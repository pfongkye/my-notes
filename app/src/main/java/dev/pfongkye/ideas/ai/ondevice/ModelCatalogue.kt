package dev.pfongkye.ideas.ai.ondevice

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
enum class ModelTask {
    @SerialName("speech-to-text")
    SPEECH_TO_TEXT,

    @SerialName("text+image")
    TEXT_IMAGE,

    @SerialName("embeddings")
    EMBEDDINGS,
}

@Serializable
enum class ModelRuntime {
    @SerialName("litert-lm")
    LITERT_LM,

    @SerialName("whisper.cpp")
    WHISPER_CPP,
}

/**
 * One downloadable model. [sizeBytes] and [sha256] are exact values and stay null until they are known
 * from a trusted source: they are never guessed. [approxSizeBytes] is only a hint for the space check and
 * the screen. The real size comes from the server's Content-Length and the real hash from the
 * Hugging Face X-Linked-Etag header (see [ModelDownloader]). [revision] pins a Hugging Face commit when set.
 */
@Serializable
data class CatalogueModel(
    val id: String,
    val displayName: String,
    val task: ModelTask,
    val runtime: ModelRuntime,
    val url: String,
    val fileName: String,
    val revision: String? = null,
    val sizeBytes: Long? = null,
    val approxSizeBytes: Long? = null,
    val sha256: String? = null,
    val licenseName: String,
    val licenseUrl: String,
    val licenseGated: Boolean = false,
    val hfTokenRequired: Boolean = false,
    val minRamGb: Int? = null,
    val benchmarkSupported: Boolean = false,
    /** True when the model can transcribe audio (LiteRT-LM audio input). */
    val supportsAudio: Boolean = false,
) {
    /** Best known size for planning: the exact size, else the hint, else null. */
    val expectedSizeBytes: Long? get() = sizeBytes ?: approxSizeBytes
}

@Serializable
private data class CatalogueFile(val version: Int = 1, val models: List<CatalogueModel>)

class CatalogueException(message: String) : Exception(message)

class ModelCatalogue(val models: List<CatalogueModel>) {
    fun find(id: String): CatalogueModel? = models.firstOrNull { it.id == id }

    companion object {
        const val ASSET_PATH = "models/catalogue.json"

        private val json = Json { ignoreUnknownKeys = true }
        private val ID_PATTERN = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        private val SHA256_PATTERN = Regex("[0-9a-f]{64}")

        /** Parses and validates. Throws [CatalogueException] for malformed or inconsistent input. */
        fun parse(text: String): ModelCatalogue {
            val file = try {
                json.decodeFromString<CatalogueFile>(text)
            } catch (e: SerializationException) {
                throw CatalogueException("Malformed model catalogue: ${e.message?.lineSequence()?.firstOrNull()}")
            } catch (e: IllegalArgumentException) {
                throw CatalogueException("Malformed model catalogue: ${e.message?.lineSequence()?.firstOrNull()}")
            }
            val seen = mutableSetOf<String>()
            file.models.forEach { model ->
                validate(model)
                if (!seen.add(model.id)) throw CatalogueException("Duplicate model id ${model.id}")
            }
            return ModelCatalogue(file.models)
        }

        private fun validate(m: CatalogueModel) {
            fun fail(reason: String): Nothing = throw CatalogueException("Model ${m.id}: $reason")
            if (!ID_PATTERN.matches(m.id)) fail("invalid id")
            if (m.displayName.isBlank()) fail("empty displayName")
            if (m.fileName.isBlank() || m.fileName.any { it == '/' || it == '\\' } || m.fileName.startsWith(".")) {
                fail("invalid fileName")
            }
            if (!m.url.startsWith("https://")) fail("url must be https")
            if (!m.licenseUrl.startsWith("https://")) fail("licenseUrl must be https")
            if (m.licenseName.isBlank()) fail("empty licenseName")
            if (m.sha256 != null && !SHA256_PATTERN.matches(m.sha256)) fail("sha256 must be 64 lowercase hex characters")
            if (m.sizeBytes != null && m.sizeBytes <= 0) fail("sizeBytes must be positive")
            if (m.approxSizeBytes != null && m.approxSizeBytes <= 0) fail("approxSizeBytes must be positive")
            if (m.minRamGb != null && m.minRamGb <= 0) fail("minRamGb must be positive")
            if (m.supportsAudio && m.runtime != ModelRuntime.LITERT_LM) fail("only litert-lm models can take audio input")
            if (m.benchmarkSupported && m.runtime != ModelRuntime.LITERT_LM) fail("only litert-lm models can be benchmarked")
        }
    }
}
