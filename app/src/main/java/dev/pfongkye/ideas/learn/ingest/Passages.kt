package dev.pfongkye.ideas.learn.ingest

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/**
 * A piece of a source under one heading. [id] is "p" and the 1-based position in the source text, so the same text
 * always gives the same ids. [hash] detects that a passage changed. [headingPath] holds the headings above, outermost first.
 */
data class Passage(
    val id: String,
    val headingPath: List<String>,
    val level: Int,
    val text: String,
    val hash: String,
) {
    val heading: String get() = headingPath.lastOrNull().orEmpty()
}

/** Cleans extracted text before it is split. */
object TextCleaner {
    fun clean(raw: String): String {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n').replace('\u00A0', ' ').replace("\u200B", "")
        // A word cut at the end of a line by a hyphen is joined (scanned and PDF text). A real compound keeps its hyphen
        // when the next line starts in upper case.
        text = text.replace(Regex("(\\p{L})-\\n(\\p{Ll})"), "$1$2")
        val lines = text.lines().map { it.replace(Regex("[ \\t]+"), " ").trim() }
        val kept = lines.filterNot { isPageNumber(it) }
        return kept.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun isPageNumber(line: String) =
        Regex("^(page |p\\. ?)?\\d{1,4}( ?/ ?\\d{1,4})?$", RegexOption.IGNORE_CASE).matches(line) ||
            Regex("^- ?\\d{1,4} ?-$").matches(line)
}

/** Splits cleaned text into [Passage]s at its headings (R38.4). */
object PassageSplitter {
    /** A long section is cut at paragraph breaks into passages of about this many characters. */
    const val MAX_PASSAGE_CHARS = 1_500

    private val markdownHeading = Regex("^(#{1,6})\\s+(.+?)\\s*#*$")
    private val numberedHeading = Regex("^(\\d{1,2}(\\.\\d{1,2}){0,3})[.)]?\\s+\\p{Lu}[^.!?;]{2,70}$")
    private val chapterHeading = Regex("^(chapter|chapitre|section|partie|part)\\s+[\\dIVXivx]+.{0,60}$", RegexOption.IGNORE_CASE)

    fun split(text: String): List<Passage> {
        val lines = TextCleaner.clean(text).lines()
        val sections = mutableListOf<Triple<List<String>, Int, StringBuilder>>()
        val path = ArrayList<Pair<Int, String>>()
        var current = Triple<List<String>, Int, StringBuilder>(emptyList(), 0, StringBuilder())
        fun flush() {
            if (current.third.isNotBlank()) sections += current
        }
        for ((i, line) in lines.withIndex()) {
            val heading = headingOf(lines, i)
            if (heading != null) {
                flush()
                val (level, title) = heading
                while (path.isNotEmpty() && path.last().first >= level) path.removeAt(path.lastIndex)
                path += level to title
                current = Triple(path.map { it.second }, level, StringBuilder())
            } else {
                current.third.append(line).append('\n')
            }
        }
        flush()
        val passages = mutableListOf<Passage>()
        for ((headingPath, level, body) in sections) {
            for (part in cutLong(body.toString().trim())) {
                passages += Passage("p${passages.size + 1}", headingPath, level, part, sha(part))
            }
        }
        return passages
    }

    /** The headings of [passages] in order, for the preview. A heading that spans several passages appears once. */
    fun outline(passages: List<Passage>): List<OutlineEntry> {
        val out = mutableListOf<OutlineEntry>()
        for (p in passages) {
            val title = p.heading
            if (title.isBlank()) continue
            val last = out.lastOrNull()
            if (last != null && last.title == title && last.level == p.level) {
                out[out.lastIndex] = last.copy(passages = last.passages + 1)
            } else {
                out += OutlineEntry(p.level.coerceAtLeast(1), title, 1)
            }
        }
        return out
    }

    private fun headingOf(lines: List<String>, i: Int): Pair<Int, String>? {
        val line = lines[i]
        if (line.isBlank()) return null
        markdownHeading.matchEntire(line)?.let { return it.groupValues[1].length to it.groupValues[2].trim() }
        // Plain text headings count only on a line of their own between blank lines, so a sentence is never taken for one.
        val alone = (i == 0 || lines[i - 1].isBlank()) && (i == lines.lastIndex || lines[i + 1].isBlank())
        if (!alone || line.length > 80) return null
        numberedHeading.matchEntire(line)?.let { return (it.groupValues[1].count { c -> c == '.' } + 1).coerceAtMost(6) to line }
        if (chapterHeading.matches(line)) return 1 to line
        val letters = line.filter { it.isLetter() }
        if (letters.length >= 4 && letters.all { it.isUpperCase() } && !line.endsWith(".")) return 1 to line
        return null
    }

    private fun cutLong(body: String): List<String> {
        if (body.length <= MAX_PASSAGE_CHARS) return listOf(body)
        val parts = mutableListOf<String>()
        val buffer = StringBuilder()
        for (paragraph in body.split(Regex("\n\\s*\n"))) {
            for (piece in sentencesIfLong(paragraph)) {
                if (buffer.isNotEmpty() && buffer.length + piece.length + 2 > MAX_PASSAGE_CHARS) {
                    parts += buffer.toString().trim()
                    buffer.clear()
                }
                if (buffer.isNotEmpty()) buffer.append("\n\n")
                buffer.append(piece)
            }
        }
        if (buffer.isNotBlank()) parts += buffer.toString().trim()
        return parts
    }

    private fun sentencesIfLong(paragraph: String): List<String> {
        if (paragraph.length <= MAX_PASSAGE_CHARS) return listOf(paragraph)
        val out = mutableListOf<String>()
        val buffer = StringBuilder()
        for (sentence in paragraph.split(Regex("(?<=[.!?])\\s+"))) {
            if (buffer.isNotEmpty() && buffer.length + sentence.length + 1 > MAX_PASSAGE_CHARS) {
                out += buffer.toString()
                buffer.clear()
            }
            if (buffer.isNotEmpty()) buffer.append(' ')
            buffer.append(sentence)
        }
        if (buffer.isNotEmpty()) out += buffer.toString()
        // A "sentence" with no stop at all is cut hard so that no passage exceeds the limit by much.
        return out.flatMap { if (it.length > MAX_PASSAGE_CHARS * 2) it.chunked(MAX_PASSAGE_CHARS) else listOf(it) }
    }

    private fun sha(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
}

data class OutlineEntry(val level: Int, val title: String, val passages: Int)

/** Matches a quote against a text ignoring case, accents, quote styles, dashes and white space. */
object TextMatch {
    fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
        val sb = StringBuilder(decomposed.length)
        var lastSpace = true
        for (c in decomposed) {
            val mapped = when {
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> continue
                c == '\u2019' || c == '\u2018' || c == '\u02BC' -> '\''
                c == '\u201C' || c == '\u201D' || c == '\u00AB' || c == '\u00BB' -> '"'
                c == '\u2013' || c == '\u2014' || c == '\u2212' -> '-'
                c.isWhitespace() -> ' '
                else -> c.lowercaseChar()
            }
            if (mapped == ' ') {
                if (!lastSpace) sb.append(' ')
                lastSpace = true
            } else {
                sb.append(mapped)
                lastSpace = false
            }
        }
        return sb.toString().trim()
    }

    /** True when [quote] appears in [text], exactly or after [normalize]. */
    fun contains(text: String, quote: String): Boolean {
        if (quote.isBlank()) return false
        if (text.contains(quote)) return true
        val q = normalize(quote).trim('.', ' ', '"', '\'', '\u2026')
        if (q.isEmpty()) return false
        return normalize(text).contains(q)
    }

    /** A prompt reduced to its words, for the duplicate test. */
    fun promptKey(prompt: String): String =
        normalize(prompt).replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex(" +"), " ").trim()
}

/** A rough language guess for a text. Returns "fr", "en" or null when there is too little to tell. */
object LanguageGuess {
    private val fr = setOf("le", "la", "les", "des", "une", "est", "et", "que", "qui", "dans", "pour", "pas", "sur", "avec", "au", "du", "ce", "sont")
    private val en = setOf("the", "and", "is", "of", "to", "in", "that", "for", "with", "are", "this", "as", "on", "it", "by", "was")

    fun guess(text: String): String? {
        val words = text.lowercase(Locale.ROOT).split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }.take(400)
        if (words.size < 20) return null
        val f = words.count { it in fr }
        val e = words.count { it in en }
        return when {
            f >= 3 && f > e * 1.3 -> "fr"
            e >= 3 && e > f * 1.3 -> "en"
            else -> null
        }
    }
}
