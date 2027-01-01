package dev.pfongkye.ideas.learn.ingest

import java.util.Locale

/** The main text of a web page as markdown-like lines (headings start with `#`), plus what the page says about itself. */
data class ExtractedPage(val title: String?, val language: String?, val text: String, val metadata: PageMetadata)

/**
 * A small HTML reader for the main text of a page, with no library. It keeps the region of `main`, `article` or `body`,
 * drops scripts, menus, footers, forms and similar blocks (by tag and by class or id name), turns `h1` to `h6` into
 * `#` headings and keeps paragraphs and list items. Code blocks (`pre`) are dropped when [dropCodeBlocks] is set, which
 * the caller does for MDN (R40.4).
 */
object HtmlExtractor {
    private val skipTags = setOf(
        "script", "style", "noscript", "template", "svg", "math", "nav", "header", "footer", "aside", "form", "button",
        "iframe", "select", "textarea", "head", "figure", "dialog",
    )
    private val voidTags = setOf("br", "img", "hr", "input", "meta", "link", "source", "wbr", "area", "base", "col", "embed", "param", "track")
    private val blockTags = setOf("p", "div", "section", "article", "main", "li", "ul", "ol", "tr", "table", "blockquote", "dd", "dt", "dl", "pre", "br", "hr", "figcaption", "details", "summary")
    private val noiseName = Regex(
        "(^|[\\s_-])(nav|navbar|navbox|menu|sidebar|footer|cookie|cookies|banner|advert|ads|share|social|breadcrumb|breadcrumbs|toc|reflist|references|mw-editsection|noprint|hatnote)($|[\\s_-])",
        RegexOption.IGNORE_CASE,
    )
    private val tag = Regex("<(/?)([a-zA-Z][a-zA-Z0-9]*)([^>]*)>|<!--.*?-->|<![^>]*>", RegexOption.DOT_MATCHES_ALL)
    private val attr = Regex("([a-zA-Z_:][-a-zA-Z0-9_:.]*)\\s*(?:=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+)))?")

    fun extract(html: String, dropCodeBlocks: Boolean = false): ExtractedPage {
        val metadata = metadata(html)
        val region = region(html)
        val text = render(region, dropCodeBlocks)
        return ExtractedPage(metadata.title, metadata.language, text, metadata)
    }

    fun metadata(html: String): PageMetadata {
        val licenseUrls = mutableListOf<String>()
        var ogTitle: String? = null
        var lang: String? = null
        for (m in tag.findAll(html)) {
            if (m.groupValues[2].isEmpty()) continue
            val name = m.groupValues[2].lowercase(Locale.ROOT)
            if (m.groupValues[1].isNotEmpty()) continue
            val attrs = attributes(m.groupValues[3])
            when (name) {
                "html" -> lang = attrs["lang"] ?: attrs["xml:lang"]
                "link", "a" -> if (attrs["rel"]?.split(' ')?.any { it.equals("license", true) } == true) attrs["href"]?.let(licenseUrls::add)
                "meta" -> {
                    val key = (attrs["name"] ?: attrs["property"] ?: "").lowercase(Locale.ROOT)
                    val content = attrs["content"].orEmpty()
                    if (key == "og:title") ogTitle = decode(content)
                    if ((key == "license" || key == "dc.rights" || key == "dcterms.license") && content.isNotBlank()) licenseUrls += content
                }
            }
        }
        // A licence link in a footer without rel="license" still counts as a declaration, after the explicit ones.
        Regex("https?://(?:www\\.)?creativecommons\\.org/licenses/[a-z-]+/\\d\\.\\d/?").findAll(html).forEach { licenseUrls += it.value }
        val title = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)
            ?.groupValues?.get(1)?.let { collapse(decode(it)) }?.takeIf { it.isNotBlank() }
        return PageMetadata(
            title = ogTitle?.takeIf { it.isNotBlank() } ?: title ?: firstHeading(html),
            language = lang?.lowercase(Locale.ROOT)?.substringBefore('-')?.takeIf { it.length in 2..3 },
            licenseUrls = licenseUrls.distinct(),
        )
    }

    private fun firstHeading(html: String): String? =
        Regex("<h1[^>]*>(.*?)</h1>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(html)
            ?.groupValues?.get(1)?.let { collapse(decode(it.replace(Regex("<[^>]+>"), ""))) }?.takeIf { it.isNotBlank() }

    private fun region(html: String): String {
        for (name in listOf("main", "article", "body")) {
            val open = Regex("<$name(\\s[^>]*)?>", RegexOption.IGNORE_CASE).find(html) ?: continue
            val close = html.lastIndexOf("</$name", ignoreCase = true)
            if (close > open.range.last) return html.substring(open.range.last + 1, close)
        }
        return html
    }

    private fun render(html: String, dropCode: Boolean): String {
        val out = StringBuilder()
        // Each open element is (name, skipped). A skipped element hides everything until it closes.
        val stack = ArrayList<Pair<String, Boolean>>()
        var skipDepth = 0
        var headingLevel = 0
        val heading = StringBuilder()
        var pos = 0
        fun text(raw: String) {
            if (skipDepth > 0 || raw.isEmpty()) return
            val decoded = decode(raw)
            if (headingLevel > 0) heading.append(decoded) else out.append(decoded)
        }
        for (m in tag.findAll(html)) {
            text(html.substring(pos, m.range.first))
            pos = m.range.last + 1
            val name = m.groupValues[2].lowercase(Locale.ROOT)
            if (name.isEmpty()) continue
            val closing = m.groupValues[1].isNotEmpty()
            if (name in voidTags) {
                if (!closing && skipDepth == 0 && name == "br") out.append('\n')
                continue
            }
            if (!closing) {
                val attrs = attributes(m.groupValues[3])
                val noisy = noiseName.containsMatchIn(attrs["class"].orEmpty()) || noiseName.containsMatchIn(attrs["id"].orEmpty()) ||
                    attrs["hidden"] != null || attrs["aria-hidden"] == "true"
                val skip = name in skipTags || noisy || (dropCode && name == "pre")
                stack += name to skip
                if (skip) skipDepth++
                if (skipDepth == 0) {
                    if (name in blockTags) out.append('\n')
                    if (name.length == 2 && name[0] == 'h' && name[1] in '1'..'6') {
                        headingLevel = name[1] - '0'
                        heading.clear()
                    }
                    if (name == "li") out.append("- ")
                }
            } else {
                val index = stack.indexOfLast { it.first == name }
                if (index < 0) continue
                while (stack.size > index) {
                    val (popped, skipped) = stack.removeAt(stack.lastIndex)
                    if (skipped) skipDepth--
                    if (skipDepth == 0 && popped == name) {
                        if (headingLevel > 0 && popped.length == 2 && popped[0] == 'h') {
                            val title = collapse(heading.toString())
                            if (title.isNotBlank()) out.append("\n\n").append("#".repeat(headingLevel)).append(' ').append(title).append("\n\n")
                            headingLevel = 0
                        } else if (popped in blockTags) {
                            out.append('\n')
                        }
                    }
                }
            }
        }
        text(html.substring(pos))
        val lines = out.toString().lines().map { collapse(it) }
        return TextCleaner.clean(lines.joinToString("\n"))
    }

    private fun attributes(raw: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (m in attr.findAll(raw)) {
            val value = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[4] }
            map[m.groupValues[1].lowercase(Locale.ROOT)] = decode(value)
        }
        return map
    }

    private fun collapse(text: String) = text.replace(Regex("\\s+"), " ").trim()

    private val named = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "laquo" to "\u00AB", "raquo" to "\u00BB",
        "eacute" to "é", "egrave" to "è", "ecirc" to "ê", "euml" to "ë", "agrave" to "à", "acirc" to "â", "ccedil" to "ç",
        "icirc" to "î", "iuml" to "ï", "ocirc" to "ô", "ugrave" to "ù", "ucirc" to "û", "uuml" to "ü", "oelig" to "œ",
        "Eacute" to "É", "Egrave" to "È", "Agrave" to "À", "Ccedil" to "Ç", "ndash" to "\u2013", "mdash" to "\u2014",
        "rsquo" to "\u2019", "lsquo" to "\u2018", "ldquo" to "\u201C", "rdquo" to "\u201D", "hellip" to "\u2026", "middot" to "\u00B7",
        "copy" to "\u00A9", "times" to "\u00D7", "minus" to "\u2212", "deg" to "\u00B0",
    )

    fun decode(text: String): String {
        if (!text.contains('&')) return text
        return Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(text) { m ->
            val body = m.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") -> body.substring(2).toIntOrNull(16)?.let(::codePoint)
                body.startsWith("#") -> body.substring(1).toIntOrNull()?.let(::codePoint)
                else -> named[body]
            } ?: m.value
        }
    }

    private fun codePoint(cp: Int): String? = if (cp in 1..0x10FFFF) String(Character.toChars(cp)) else null
}
