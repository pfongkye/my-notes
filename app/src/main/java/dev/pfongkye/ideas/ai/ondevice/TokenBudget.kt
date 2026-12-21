package dev.pfongkye.ideas.ai.ondevice

/**
 * Pure token budget for one on-device engine call. No tokenizer is available on the JVM, so sizes are estimated
 * from characters.
 *
 * [CHARS_PER_TOKEN] is 3. Gemma's tokenizer gives about 4 characters per token for plain English, about 3.3 for
 * French (accents and longer words split more) and fewer for digits, URLs, names and OCR noise. The diagnostics of
 * `StructuringDiagnostics` use 4 for a typical figure. A budget must not run over the 8192 token context, so it
 * uses 3, which over-counts typical text by a quarter to a third and keeps the budget safe for French.
 *
 * One call holds the prompt, the input and the reply: `prompt + input + [OUTPUT_TOKENS] + [MARGIN_TOKENS]` must
 * fit [CONTEXT_TOKENS] (= [LiteRtLmOnDeviceEngineFactory.MAX_NUM_TOKENS]). The margin covers the chat template and the
 * estimate error.
 */
object TokenBudget {
    const val CONTEXT_TOKENS = LiteRtLmOnDeviceEngineFactory.MAX_NUM_TOKENS
    const val CHARS_PER_TOKEN = 3

    /** Room for the reply: a card of about 700 tokens, with some slack. */
    const val OUTPUT_TOKENS = 900
    const val MARGIN_TOKENS = 500

    /** A chunk sent to be condensed stays well under the full budget, so each call is quick. */
    const val CHUNK_MAX_CHARS = 6_000

    /** What one page of text can hold at most, a dense A4 page being about 3000 to 4000 characters. */
    const val PAGE_MAX_CHARS = 4_000

    /** The most text on-device structuring accepts, condensed or not: [ImageSizing.MAX_PDF_PAGES] pages. */
    const val HARD_MAX_CHARS = ImageSizing.MAX_PDF_PAGES * PAGE_MAX_CHARS

    fun estimateTokens(chars: Int): Int = (chars + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN

    /** The most input characters a call can carry beside a prompt of [promptChars] characters. */
    fun maxInputChars(promptChars: Int): Int =
        maxOf(0, (CONTEXT_TOKENS - OUTPUT_TOKENS - MARGIN_TOKENS - estimateTokens(promptChars)) * CHARS_PER_TOKEN)

    /** Size of one chunk to condense with a prompt of [promptChars] characters. */
    fun chunkChars(promptChars: Int): Int = minOf(CHUNK_MAX_CHARS, maxInputChars(promptChars))

    /**
     * Splits [text] into pieces of at most [max] characters. Sections (lines starting with `## `, one per page or
     * document) stay together when they fit, otherwise they are cut at paragraphs, then lines, then anywhere.
     * Small neighbours are packed into one piece. No text is lost apart from the blank lines between pieces.
     */
    fun chunk(text: String, max: Int): List<String> {
        require(max > 0) { "max must be positive" }
        val units = sections(text).flatMap { split(it, max) }
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (unit in units) {
            if (current.isNotEmpty() && current.length + 2 + unit.length > max) {
                chunks += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append("\n\n")
            current.append(unit)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks
    }

    private fun sections(text: String): List<String> {
        val out = mutableListOf<String>()
        var current = StringBuilder()
        for (line in text.trim().lines()) {
            if (line.startsWith("## ") && current.isNotBlank()) {
                out += current.toString().trim()
                current = StringBuilder()
            }
            current.append(line).append('\n')
        }
        if (current.isNotBlank()) out += current.toString().trim()
        return out
    }

    private fun split(piece: String, max: Int): List<String> {
        if (piece.length <= max) return listOf(piece)
        val paragraphs = piece.split(Regex("\n\\s*\n")).filter { it.isNotBlank() }
        if (paragraphs.size > 1) return paragraphs.flatMap { split(it.trim(), max) }
        val lines = piece.lines().filter { it.isNotBlank() }
        if (lines.size > 1) return lines.flatMap { split(it, max) }
        return piece.chunked(max)
    }
}
