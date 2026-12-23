package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.ai.PromptEcho
import java.util.Locale

/**
 * Light clean-up of a transcript before it goes into a text item of a form. Pure functions, French and English.
 *
 * - Fillers are removed (euh, heu, hum, hmm, ben, bah, um, uh, er...).
 * - Spaces are collapsed and the text is trimmed.
 * - One closing full stop is dropped when the text is a single sentence, because a form field is not a sentence
 *   ("Dupont." becomes "Dupont"). Longer text keeps its punctuation.
 * - With [normalise], spoken dates, numbers and phone numbers become digits (see [SpokenNumbers]).
 *
 * The cleaner never invents words: apart from the fillers, only numbers and dates are rewritten.
 */
object DictationCleaner {
    private const val EDGE = """(?<![\p{L}\p{N}'’-])"""
    private const val END = """(?![\p{L}\p{N}'’-])"""

    /** Fillers in any letter case. */
    private val FILLERS = Regex(
        EDGE + """(?:e+uh+|heu+|hum+|hmm+|mmh+|mm+|um+|uhm+|uh+|erm|er|ah+|beh|bah)""" + END + """[,;.…]*""",
        RegexOption.IGNORE_CASE,
    )

    /** "ben" is also a first name, so only the lower case word counts, or a capital at the very start followed by a comma. */
    private val BEN = Regex(EDGE + """ben""" + END + """,?""")
    private val BEN_AT_START = Regex("""^\s*Ben,""")

    private val SPACE_BEFORE_PUNCTUATION = Regex("""\s+([,;.])""")
    private val REPEATED_COMMA = Regex(""",(\s*,)+""")
    private val WHITESPACE = Regex("""\s+""")

    /**
     * Cleans [raw]. [language] is a BCP-47 tag or null; it only decides which language wins when a number word exists
     * in both (it never changes the output for text that is clearly French or English).
     */
    fun clean(raw: String, language: String? = null, normalise: Boolean = true): String {
        var text = stripFillers(PromptEcho.strip(raw))
        if (normalise) text = SpokenNumbers.normalise(text, language)
        text = dropClosingFullStop(text)
        return if (normalise) SpokenNumbers.dropLeadingArticle(text) else text
    }

    /** Removes the fillers, collapses spaces and trims. Capitalises the first letter if the text began with a capital filler. */
    fun stripFillers(raw: String): String {
        val startsUpper = raw.trimStart().firstOrNull()?.isUpperCase() == true
        var text = raw.replace(BEN_AT_START, " ").replace(FILLERS, " ").replace(BEN, " ")
        text = text.replace(WHITESPACE, " ").replace(SPACE_BEFORE_PUNCTUATION, "$1").replace(REPEATED_COMMA, ",")
        text = text.trim().trimStart(',', ';', ' ').trim()
        if (startsUpper && text.isNotEmpty() && text[0].isLowerCase() && text != raw.trim()) {
            text = text.replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
        return text
    }

    private fun dropClosingFullStop(text: String): String {
        if (!text.endsWith('.') || text.endsWith("..")) return text
        val sentenceMarks = text.count { it == '.' || it == '!' || it == '?' }
        return if (sentenceMarks == 1) text.dropLast(1).trimEnd() else text
    }
}
