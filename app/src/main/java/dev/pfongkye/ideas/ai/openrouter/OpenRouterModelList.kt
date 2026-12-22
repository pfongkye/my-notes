package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.CloudGateway
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File

/** Which catalogue to read: models that produce text, or the speech-to-text models, which the default list leaves out. */
enum class ModelKind(val path: String, val fileName: String) {
    TEXT("/v1/models", "models-text.json"),
    TRANSCRIPTION("/v1/models?output_modalities=transcription", "models-transcription.json"),
}

/**
 * [fetchedAtMillis] says when the list was read from OpenRouter. [refreshError] is set when [fromCache] is true because a
 * refresh was tried and failed, so the UI can say the list may be out of date.
 */
data class ModelList(
    val models: List<CloudModel>,
    val fetchedAtMillis: Long,
    val fromCache: Boolean,
    val refreshError: AiException? = null,
)

/**
 * The OpenRouter model list: a public, keyless `GET /api/v1/models` kept in a file with the time it was read. It works
 * offline from that file and is refreshed on demand or when older than [maxAgeMillis]. The request carries no user
 * data. It goes through [CloudGateway.sendPublic], so it is refused while "Privacy: on-device only" is on, and then
 * the cached list is still served.
 */
class OpenRouterModelList(
    private val gateway: CloudGateway,
    private val cacheDir: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val baseUrl: String = OPENROUTER_BASE_URL,
    private val maxAgeMillis: Long = DAY_MILLIS,
) {
    @Serializable
    private class Stored(val fetchedAt: Long, val models: List<CloudModel>)

    private val json = Json { ignoreUnknownKeys = true }

    /** The cached list, or a fresh one when [refresh] is true or the cache is older than the limit. Throws when no list can be had. */
    suspend fun load(kind: ModelKind, refresh: Boolean = false): ModelList {
        val cached = readCache(kind)
        if (cached != null && !refresh && now() - cached.fetchedAt in 0 until maxAgeMillis) {
            return ModelList(cached.models, cached.fetchedAt, fromCache = true)
        }
        return try {
            val response = gateway.sendPublic(
                Request.Builder().url("${baseUrl.trimEnd('/')}${kind.path}").header("Accept", "application/json").get().build(),
            )
            val models = try {
                OpenRouterModelParser.parse(response.body)
            } catch (_: Exception) {
                throw AiException.InvalidOutput("Unreadable model list from OpenRouter")
            }
            val stored = Stored(now(), models)
            writeCache(kind, stored)
            ModelList(models, stored.fetchedAt, fromCache = false)
        } catch (e: AiException) {
            if (cached == null) throw e
            ModelList(cached.models, cached.fetchedAt, fromCache = true, refreshError = e)
        }
    }

    /** The cached list without any request, or null. */
    suspend fun cached(kind: ModelKind): ModelList? =
        readCache(kind)?.let { ModelList(it.models, it.fetchedAt, fromCache = true) }

    private suspend fun readCache(kind: ModelKind): Stored? = withContext(Dispatchers.IO) {
        try {
            json.decodeFromString<Stored>(File(cacheDir, kind.fileName).readText())
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun writeCache(kind: ModelKind, stored: Stored) = withContext(Dispatchers.IO) {
        try {
            cacheDir.mkdirs()
            val tmp = File(cacheDir, kind.fileName + ".tmp")
            tmp.writeText(json.encodeToString(Stored.serializer(), stored))
            if (!tmp.renameTo(File(cacheDir, kind.fileName))) tmp.delete()
        } catch (_: Exception) {
            // The list is still returned. Only the offline copy is lost.
        }
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
