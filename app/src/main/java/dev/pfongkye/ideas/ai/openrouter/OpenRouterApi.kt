package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.AiConfig
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Request

/** Base of the API. Paths below it start with `/v1`, so the full chat URL is `https://openrouter.ai/api/v1/chat/completions`. */
const val OPENROUTER_BASE_URL = "https://openrouter.ai/api"

/** Identifies the app in OpenRouter's analytics (`HTTP-Referer` and the title). Neither carries user data. */
private const val APP_REFERER = "https://github.com/pfongkye/my-notes"
private const val APP_TITLE = "Ideas"

internal fun Request.Builder.openRouterHeaders(apiKey: String): Request.Builder =
    header("Authorization", "Bearer $apiKey")
        .header("HTTP-Referer", APP_REFERER)
        .header("X-OpenRouter-Title", APP_TITLE)
        .header("X-Title", APP_TITLE)

/**
 * Adds the `provider` preferences. With the data collection setting on, `data_collection: "deny"` keeps the request
 * on endpoints that do not store or train on prompts, so a request may find no endpoint and fail with an error.
 */
internal fun JsonObjectBuilder.openRouterProviderPrefs(config: AiConfig) {
    if (!config.openRouterDenyDataCollection) return
    put("provider", buildJsonObject { put("data_collection", "deny") })
}
