package dev.pfongkye.ideas.ai.openrouter

import dev.pfongkye.ideas.ai.Capability
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/**
 * One entry of `GET /api/v1/models`. Prices are US dollars per token, or null when the model has no fixed price
 * (OpenRouter sends "-1" for routers). Only what the app shows or filters on is kept.
 */
@Serializable
data class CloudModel(
    val id: String,
    val name: String,
    @SerialName("prompt_price") val promptPrice: Double? = null,
    @SerialName("completion_price") val completionPrice: Double? = null,
    @SerialName("context_length") val contextLength: Int? = null,
    @SerialName("input_modalities") val inputModalities: Set<String> = emptySet(),
    @SerialName("output_modalities") val outputModalities: Set<String> = emptySet(),
)

object OpenRouterModelParser {
    /** Reads the `data` array. Entries without an id are skipped, and a field of an unexpected type reads as unknown. */
    fun parse(body: String): List<CloudModel> {
        val root = Json.parseToJsonElement(body).jsonObject
        val data = root["data"]?.jsonArray ?: return emptyList()
        return data.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val id = obj.string("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val architecture = obj["architecture"] as? JsonObject
            val pricing = obj["pricing"] as? JsonObject
            CloudModel(
                id = id,
                name = obj.string("name")?.takeIf { it.isNotBlank() } ?: id,
                promptPrice = pricing?.price("prompt"),
                completionPrice = pricing?.price("completion"),
                contextLength = (obj["context_length"] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() },
                inputModalities = architecture?.strings("input_modalities").orEmpty(),
                outputModalities = architecture?.strings("output_modalities").orEmpty(),
            )
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.strings(key: String): Set<String> =
        (this[key] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()

    /** Prices arrive as strings such as "0.00000015". A negative value means "varies". */
    private fun JsonObject.price(key: String): Double? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()?.takeIf { it >= 0 }
}

/** Which models a step can use, from the modalities the catalogue lists. */
object ModelFilter {
    /** Text in and text out. */
    fun forStructuring(models: List<CloudModel>) =
        models.filter { "text" in it.inputModalities && "text" in it.outputModalities }

    /** Image input and text out. PDFs go through the same models: OpenRouter parses a PDF for a model without file input. */
    fun forImageReading(models: List<CloudModel>) =
        models.filter { "image" in it.inputModalities && "text" in it.outputModalities }

    fun forSpeech(models: List<CloudModel>) = models.filter { "transcription" in it.outputModalities }

    fun forCapability(capability: Capability, models: List<CloudModel>) = when (capability) {
        Capability.STRUCTURING, Capability.FORM_FILLING, Capability.ANSWERING -> forStructuring(models)
        Capability.IMAGE_READING -> forImageReading(models)
        Capability.SPEECH_TO_TEXT -> forSpeech(models)
        Capability.EMBEDDINGS -> models.filter { "embeddings" in it.outputModalities }
    }

    /** Case-insensitive match on the name or the id. A blank query keeps everything. */
    fun search(models: List<CloudModel>, query: String): List<CloudModel> {
        val q = query.trim()
        if (q.isEmpty()) return models
        return models.filter { it.name.contains(q, ignoreCase = true) || it.id.contains(q, ignoreCase = true) }
    }
}

object PriceFormat {
    /**
     * The price of one million tokens in US dollars in the number format of [locale] ("$0.15", "0,15 $US"), or null
     * when the price is not known.
     */
    fun perMillion(pricePerToken: Double?, locale: Locale): String? {
        if (pricePerToken == null) return null
        val format = NumberFormat.getCurrencyInstance(locale).apply {
            currency = Currency.getInstance("USD")
            minimumFractionDigits = 2
            maximumFractionDigits = 3
        }
        return format.format(pricePerToken * 1_000_000)
    }

    /** True when both token prices are zero, so the UI can say "free". */
    fun isFree(model: CloudModel) = model.promptPrice == 0.0 && (model.completionPrice ?: 0.0) == 0.0
}

