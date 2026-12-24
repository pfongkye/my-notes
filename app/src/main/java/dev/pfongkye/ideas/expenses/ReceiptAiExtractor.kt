package dev.pfongkye.ideas.expenses

import dev.pfongkye.ideas.ai.AiException
import kotlin.math.abs

/** A text model for the receipt step: instructions and receipt text in, the raw reply out. Throws [AiException] when it cannot run. */
fun interface ReceiptTextModel {
    suspend fun complete(system: String, user: String): String
}

/** What the AI read, and the result of the check on it. [check] is null when no paid total was known to check against. */
data class AiExtraction(val receipt: AiReceipt, val check: ReceiptCheckResult?)

/**
 * Turns receipt text into product lines with a text model, then runs [ReceiptCheck] in code (the providers have no tool
 * calling). An invalid reply is retried once. A reply whose lines do not add up is retried once with the difference and
 * the offending lines. If the second try is no better the lines are kept and [AiExtraction.check] tells the user what is
 * off. Returns null when no valid reply came, so the caller keeps the offline lines. A failure of the model
 * ([AiException]: no key, blocked, no model installed, network) counts as no reply: the registry never falls back to the cloud.
 */
class ReceiptAiExtractor(private val model: ReceiptTextModel, private val system: String) {
    suspend fun extract(text: String, digits: Int, paidTotalMinor: Long?): AiExtraction? {
        val clipped = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
        val user = "## Receipt\n${clipped.trim()}"
        var first = ask(user)
        if (first == null) first = ask("$user\n\n## Previous answer\nIt was not valid JSON of the requested shape. Answer again with only the JSON.")
        if (first == null) return null
        val firstCheck = checkOf(first, paidTotalMinor, text, digits)
        if (firstCheck == null || firstCheck.ok) return AiExtraction(first, firstCheck)
        val second = ask("$user\n\n## Check failed\n${describe(first, firstCheck, digits)}\nRead the receipt again and correct the lines. Answer with the full JSON.")
        val secondCheck = second?.let { checkOf(it, paidTotalMinor, text, digits) }
        if (second != null && secondCheck != null && better(secondCheck, firstCheck)) return AiExtraction(second, secondCheck)
        return AiExtraction(first, firstCheck)
    }

    private suspend fun ask(user: String): AiReceipt? = try {
        ReceiptAiParser.parse(model.complete(system, user))
    } catch (e: AiException) {
        null
    }

    private fun checkOf(r: AiReceipt, paid: Long?, text: String, digits: Int): ReceiptCheckResult? {
        val total = paid ?: r.totalMinor ?: return null
        return ReceiptCheck.check(r.lines, total, ReceiptLineItems.vatRecapTtcMinor(text, digits) ?: r.vatTotalMinor, ReceiptLineItems.declaredArticleCount(text) ?: r.articleCount)
    }

    private fun better(a: ReceiptCheckResult, b: ReceiptCheckResult) =
        a.ok || a.findings.size < b.findings.size || (a.findings.size == b.findings.size && abs(a.differenceMinor) < abs(b.differenceMinor))

    private fun describe(r: AiReceipt, check: ReceiptCheckResult, digits: Int): String = buildString {
        append("The lines minus discounts differ from the paid total by ").append(Money.plain(check.differenceMinor, digits))
        append(" (lines minus total, positive means too much).\n")
        for (f in check.findings) {
            when (f) {
                is ReceiptFinding.SumMismatch -> Unit
                is ReceiptFinding.QuantityTimesUnitMismatch -> append("- ${f.name}: quantity times unit price is ${Money.plain(f.expectedMinor, digits)}, line total is ${Money.plain(f.actualMinor, digits)}\n")
                is ReceiptFinding.DiscountMismatch -> append("- ${f.name}: ${f.percent}% should be about ${Money.plain(f.expectedMinor, digits)}, discount is ${Money.plain(f.actualMinor, digits)}\n")
                is ReceiptFinding.VatMismatch -> append("- The VAT recap adds up to ${Money.plain(f.vatTotalMinor, digits)}, the total is ${Money.plain(f.paidMinor, digits)}\n")
                is ReceiptFinding.ArticleCountMismatch -> append("- The quantities add up to ${f.counted} articles, the receipt says ${f.declared}\n")
            }
        }
        append("Your previous lines:\n")
        r.lines.forEach { l ->
            append("- ${l.name} | ${l.quantity.milli / 1000.0}${l.quantity.unit.orEmpty()} | unit ${Money.plain(l.unitPriceMinor, digits)} | total ${Money.plain(l.totalMinor, digits)} | discount ${Money.plain(l.discounts.sumOf { it.amountMinor }, digits)}\n")
        }
    }

    private companion object {
        const val MAX_CHARS = 20_000
    }
}
