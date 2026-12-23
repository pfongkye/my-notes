package dev.pfongkye.ideas.data

import java.text.Normalizer
import java.util.Locale

/** Text made lower case without accents, with a map from each folded character back to the original text. */
class FoldedText(val text: String, private val origin: IntArray, private val originalLength: Int) {
    /** The range of the original text that produced folded characters [start, end). */
    fun originalRange(start: Int, end: Int): IntRange {
        val from = origin[start]
        val last = origin[end - 1]
        return from until maxOf(last + 1, from + 1).coerceAtMost(originalLength)
    }
}

/**
 * Text normalisation shared by indexing and querying. Text is folded in Kotlin on both sides, so
 * ligatures that SQLite's unicode61 tokenizer does not fold (oe, ae, sz) match too. The tokenizer
 * still removes diacritics as a second layer.
 */
object SearchText {
    private const val ELLIPSIS_LIMIT = 4

    /** Lower case, no diacritics, ligatures expanded: "Eléna" -> "elena", "œuvre" -> "oeuvre". */
    fun fold(text: String): String = foldWithMap(text).text

    fun foldWithMap(text: String): FoldedText {
        val out = StringBuilder(text.length)
        val origin = IntArray(text.length * ELLIPSIS_LIMIT)
        var size = 0
        for (index in text.indices) {
            val piece = foldChar(text[index])
            for (c in piece) {
                if (size == origin.size) return foldWithMapSlow(text)
                out.append(c)
                origin[size++] = index
            }
        }
        return FoldedText(out.toString(), origin.copyOf(size), text.length)
    }

    // A single character never expands to more than a few characters, so this is only a safety net.
    private fun foldWithMapSlow(text: String): FoldedText {
        val out = StringBuilder()
        val origin = ArrayList<Int>()
        for (index in text.indices) {
            for (c in foldChar(text[index])) {
                out.append(c)
                origin += index
            }
        }
        return FoldedText(out.toString(), origin.toIntArray(), text.length)
    }

    private fun foldChar(c: Char): String {
        if (c.code < 0x80) return if (c in 'A'..'Z') (c + 32).toString() else c.toString()
        when (c) {
            'œ', 'Œ' -> return "oe"
            'æ', 'Æ' -> return "ae"
            'ß', 'ẞ' -> return "ss"
            'ø', 'Ø' -> return "o"
            'ł', 'Ł' -> return "l"
            'đ', 'Đ' -> return "d"
            'ı' -> return "i"
        }
        val decomposed = Normalizer.normalize(c.toString().lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val out = StringBuilder(decomposed.length)
        for (d in decomposed) {
            if (Character.getType(d) != Character.NON_SPACING_MARK.toInt()) out.append(d)
        }
        return out.toString()
    }

    /**
     * What the index tokenizer (unicode61) treats as part of a word: letters, all numbers (so also
     * superscripts, fractions and Roman numerals, which `Character.isLetterOrDigit` leaves out) and
     * private use. Ranking and highlighting must split text the same way as the index, or a card found
     * by SQL gets no match place and no snippet.
     */
    fun isTokenChar(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER, Character.MODIFIER_LETTER,
        Character.OTHER_LETTER, Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
        Character.PRIVATE_USE,
        -> true
        else -> false
    }

    /** Splits on anything that is not a token character. Apostrophes and hyphens split words. */
    fun tokens(text: String): List<String> {
        val result = mutableListOf<String>()
        var start = -1
        for (i in text.indices) {
            val word = isTokenChar(text[i])
            if (word && start < 0) start = i
            if (!word && start >= 0) {
                result += text.substring(start, i)
                start = -1
            }
        }
        if (start >= 0) result += text.substring(start)
        return result
    }

    private val fence = Regex("^\\s*(```|~~~).*$", RegexOption.MULTILINE)
    private val image = Regex("!\\[([^\\]]*)]\\([^)]*\\)")
    private val link = Regex("\\[([^\\]]*)]\\([^)]*\\)")
    private val heading = Regex("^\\s{0,3}#{1,6}\\s+", RegexOption.MULTILINE)
    private val quote = Regex("^\\s{0,3}>+\\s?", RegexOption.MULTILINE)
    private val listMarker = Regex("^\\s*(?:[-*+]|\\d{1,9}[.)])\\s+", RegexOption.MULTILINE)
    private val rule = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$", RegexOption.MULTILINE)
    private val doubleMarks = Regex("\\*\\*|__|~~|`")
    private val singleStar = Regex("(?<![\\w*])\\*(\\S(?:[^*\\n]*?\\S)?)\\*(?![\\w*])")
    private val singleUnderscore = Regex("(?<![\\w_])_(\\S(?:[^_\\n]*?\\S)?)_(?![\\w_])")
    private val whitespace = Regex("\\s+")

    /** Removes Markdown syntax (headings, emphasis, fences, list markers, links, quotes) and keeps the words. */
    fun stripMarkdown(markdown: String): String {
        var s = markdown
        s = fence.replace(s, "")
        s = rule.replace(s, "")
        s = image.replace(s, "$1")
        s = link.replace(s, "$1")
        s = heading.replace(s, "")
        s = quote.replace(s, "")
        s = listMarker.replace(s, "")
        s = doubleMarks.replace(s, "")
        s = singleStar.replace(s, "$1")
        s = singleUnderscore.replace(s, "$1")
        return s.replace('|', ' ')
    }

    /** Readable single line text: Markdown removed and white space collapsed. Used for snippets. */
    fun plain(markdown: String): String = whitespace.replace(stripMarkdown(markdown), " ").trim()

    /** What goes into the index for one column. */
    fun indexed(markdown: String): String = fold(plain(markdown))
}
