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
    /** The optional `payments` and `discount_total` of the reply, null when absent or invalid. [ReceiptPayments.totalMinor] is [totalMinor]. */
    val payments: ReceiptPayments? = null,
    /** The optional `store` and `time` of the reply with [date], null when none was usable. */
    val store: ReceiptStoreInfo? = null,
)

/**
 * Reads and validates the JSON a model returns for a receipt. Strict on what is kept: a line with a blank name, a
 * negative or non-integer amount, a quantity that is not positive, a discount larger than its line or a percent outside
 * 0..100 makes the whole reply invalid (null), so the caller retries or falls back to the offline parser. Unknown fields
 * are ignored, text and code fences around the object are accepted. The optional keys `payments`, `discount_total`,
 * `store` and `time` are different: an invalid one is dropped (null) and never invalidates the lines. Pure JVM.
 */
object ReceiptAiParser {
    const val MAX_LINES = 300
    const val MAX_AMOUNT_MINOR = 100_000_000L
    private const val MAX_QUANTITY_MILLI = 1_000_000L
    private const val MAX_TEXT = 120
    private const val INVALID = -1L
    private val pieceUnits = setOf("", "piece", "pieces", "pcs", "pc", "unit", "units", "u", "x")

    fun parse(raw: String): AiReceipt? {
        val obj = ModelJson.extractObject(raw) ?: return null
        val array = obj["lines"] as? JsonArray ?: return null
        if (array.isEmpty() || array.size > MAX_LINES) return null
        val lines = array.map { line(it as? JsonObject ?: return null) ?: return null }
        val total = optionalAmount(obj["total"]) ?: if (isPresent(obj["total"])) return null else null
        val vat = optionalAmount(obj["vat_total"]) ?: if (isPresent(obj["vat_total"])) return null else null
        val count = obj["article_count"]?.let { e -> if (isPresent(e)) integer(e)?.takeIf { it in 0..10_000 }?.toInt() ?: return null else null }
        val merchant = (obj["merchant"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
        val date = (obj["date"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }
        return AiReceipt(
            merchant = merchant,
            date = date,
            payments = payments(obj, total),
            store = store(obj, merchant, date),
            totalMinor = total,
            vatTotalMinor = vat,
            articleCount = count,
            lines = lines,
        )
    }

    /** `payments{card,voucher,cash,other}` and `discount_total`. A block with one invalid amount is ignored whole. */
    private fun payments(obj: JsonObject, total: Long?): ReceiptPayments? {
        val block = obj["payments"]
        var card: Long? = null
        var voucher: Long? = null
        var cash: Long? = null
        var other: Long? = null
        if (block is JsonObject) {
            val keys = listOf("card", "voucher", "cash", "other")
            val values = keys.map { k -> block[k]?.let { e -> if (isPresent(e)) amount(e) ?: return@map INVALID else null } }
            if (INVALID !in values) {
                card = values[0]
                voucher = values[1]
                cash = values[2]
                other = values[3]
            }
        }
        val discount = obj["discount_total"]?.let { e -> if (isPresent(e)) amount(e) else null }
        val result = ReceiptPayments(total, card, voucher, cash, other, discount)
        return result.takeUnless { it.isBlank }
    }

    /** `store{name,address,postcode,town}` and `time` ("HH:mm"). An invalid store block or time is ignored. */
    private fun store(obj: JsonObject, merchant: String?, date: LocalDate?): ReceiptStoreInfo? {
        fun text(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_TEXT }
        val block = obj["store"] as? JsonObject
        var name: String? = null
        var address: String? = null
        var postcode: String? = null
        var town: String? = null
        if (block != null) {
            val pc = text(block, "postcode")
            // A postcode must be 5 digits, else the whole block is not trusted.
            if (if (isPresent(block["postcode"])) pc?.matches(Regex("\\d{5}")) == true else true) {
                name = text(block, "name")
                address = text(block, "address")
                postcode = pc
                town = text(block, "town")
            }
        }
        val time = (obj["time"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.let { t ->
            Regex("([01]?\\d|2[0-3]):([0-5]\\d)").matchEntire(t)?.let { it.groupValues[1].toInt() * 60 + it.groupValues[2].toInt() }
        }
        return ReceiptStoreInfo(name ?: merchant, address, postcode, town, date, time).takeUnless { it.isBlank }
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
