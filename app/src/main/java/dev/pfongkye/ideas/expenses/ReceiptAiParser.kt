package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.ModelJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.time.LocalDate

/** What a model read from a receipt, after validation. Amounts are minor units. */
data class AiReceipt(
    val merchant: String?,
    val date: LocalDate?,
    val totalMinor: Long?,
    val vatTotalMinor: Long?,
    val articleCount: Int?,
    val lines: List<ReceiptLine>,
)

/**
 * Reads and validates the JSON a model returns for a receipt. Strict on what is kept: a line with a blank name, a
 * negative or non-integer amount, a quantity that is not positive, a discount larger than its line or a percent outside
 * 0..100 makes the whole reply invalid (null), so the caller retries or falls back to the offline parser. Unknown fields
 * are ignored, text and code fences around the object are accepted. Pure JVM.
 */
object ReceiptAiParser {
    const val MAX_LINES = 300
    const val MAX_AMOUNT_MINOR = 100_000_000L
    private const val MAX_QUANTITY_MILLI = 1_000_000L
    private val pieceUnits = setOf("", "piece", "pieces", "pcs", "pc", "unit", "units", "u", "x")

    fun parse(raw: String): AiReceipt? {
        val obj = ModelJson.extractObject(raw) ?: return null
        val array = obj["lines"] as? JsonArray ?: return null
        if (array.isEmpty() || array.size > MAX_LINES) return null
        val lines = array.map { line(it as? JsonObject ?: return null) ?: return null }
        val total = optionalAmount(obj["total"]) ?: if (isPresent(obj["total"])) return null else null
        val vat = optionalAmount(obj["vat_total"]) ?: if (isPresent(obj["vat_total"])) return null else null
        val count = obj["article_count"]?.let { e -> if (isPresent(e)) integer(e)?.takeIf { it in 0..10_000 }?.toInt() ?: return null else null }
        return AiReceipt(
            merchant = (obj["merchant"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() },
            date = (obj["date"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() },
            totalMinor = total,
            vatTotalMinor = vat,
            articleCount = count,
            lines = lines,
        )
    }

    private fun line(o: JsonObject): ReceiptLine? {
        val name = (o["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val unitText = (o["unit"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase().orEmpty()
        val unit = if (unitText in pieceUnits) null else unitText
        val quantity = decimal(o["quantity"])?.movePointRight(3)?.takeIf { it.stripTrailingZeros().scale() <= 0 }?.toLong() ?: return null
        if (quantity <= 0 || quantity > MAX_QUANTITY_MILLI) return null
        if (unit == null && quantity % 1000 != 0L) return null
        val unitPrice = amount(o["unit_price"]) ?: return null
        val total = amount(o["total"]) ?: return null
        val discountAmount = if (isPresent(o["discount_amount"])) amount(o["discount_amount"]) ?: return null else 0L
        val percent = if (isPresent(o["discount_percent"])) integer(o["discount_percent"])?.takeIf { it in 0..100 }?.toInt() ?: return null else null
        if (discountAmount > total) return null
        val discounts = if (discountAmount > 0 || percent != null) listOf(ReceiptDiscount(discountAmount, percent)) else emptyList()
        return ReceiptLine(name, ReceiptQuantity(quantity, unit), unitPrice, total, discounts)
    }

    private fun isPresent(e: JsonElement?) = e != null && !(e is JsonPrimitive && !e.isString && e.content == "null")

    private fun decimal(e: JsonElement?): BigDecimal? =
        (e as? JsonPrimitive)?.takeIf { !it.isString && isPresent(it) }?.content?.toBigDecimalOrNull()

    private fun integer(e: JsonElement?): Long? =
        decimal(e)?.takeIf { it.stripTrailingZeros().scale() <= 0 }?.toLong()

    private fun amount(e: JsonElement?): Long? = integer(e)?.takeIf { it in 0..MAX_AMOUNT_MINOR }

    private fun optionalAmount(e: JsonElement?): Long? = if (isPresent(e)) amount(e) else null
}
