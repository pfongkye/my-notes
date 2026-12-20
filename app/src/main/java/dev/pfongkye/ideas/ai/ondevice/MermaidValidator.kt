package dev.pfongkye.ideas.ai.ondevice

sealed interface MermaidCheck {
    /** [source] is cleaned and repaired, ready to store. */
    data class Valid(val source: String) : MermaidCheck

    /** [reason] is short English text, fed back to the model on the retry. */
    data class Invalid(val reason: String) : MermaidCheck
}

/**
 * Cleans, repairs and checks the Mermaid a small on-device model wrote. Pure, so it is tested on the JVM.
 * It cannot prove that Mermaid will parse the source, but it removes the usual mistakes: code fences,
 * prose around the diagram, unquoted labels with parentheses or accents, unbalanced brackets and quotes.
 */
object MermaidValidator {
    const val MAX_CHARS = 4000
    const val MAX_NODES = 40
    const val MAX_LINES = 80

    private val HEADERS = listOf("flowchart", "graph", "sequencediagram", "mindmap", "classdiagram", "statediagram-v2", "statediagram", "erdiagram")
    private val FLOW_HEADERS = setOf("flowchart", "graph")
    private val DIRECTIONS = setOf("TD", "TB", "BT", "RL", "LR")
    private val OPENERS = mapOf('[' to ']', '(' to ')', '{' to '}')
    private val CLOSERS = OPENERS.values.toSet()
    private val EDGE = Regex("""--|==|-\.""")
    private val SEQUENCE_EDGE = Regex("""(-->>|->>|-->|->|--x|-x|--\)|-\))""")
    private val LEADING_ID = Regex("""^\s*([A-Za-z_][\w-]*)""")
    private val DIRECTIVES = listOf("style ", "classdef ", "class ", "linkstyle ", "click ", "direction ", "%%")

    fun check(raw: String): MermaidCheck {
        val lines = clean(raw) ?: return MermaidCheck.Invalid("No diagram header found. Start with flowchart TD.")
        if (lines.joinToString("\n").length > MAX_CHARS) return MermaidCheck.Invalid("The diagram is too long.")
        if (lines.size > MAX_LINES) return MermaidCheck.Invalid("The diagram has too many lines.")
        val header = lines.first().trim()
        val kind = headerKind(header) ?: return MermaidCheck.Invalid("No diagram header found. Start with flowchart TD.")
        val body = lines.drop(1)
        if (body.none { it.isNotBlank() }) return MermaidCheck.Invalid("The diagram has no content after the header.")
        return when (kind) {
            in FLOW_HEADERS -> flowchart(header, body)
            else -> other(kind, header, body)
        }
    }

    /** Fences, a leading `mermaid` word and prose before the header are removed. Null when no header is found. */
    private fun clean(raw: String): List<String>? {
        var text = raw.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.contains("```")) {
            val afterOpen = text.substringAfter("```")
            val firstLine = afterOpen.substringBefore('\n').trim()
            val content = if (firstLine.isEmpty() || firstLine.all { it.isLetter() }) afterOpen.substringAfter('\n', "") else afterOpen
            text = content.substringBefore("```").trim()
        }
        val lines = text.lines().map { it.trimEnd() }.toMutableList()
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        if (lines.isNotEmpty() && lines.first().trim().equals("mermaid", ignoreCase = true)) lines.removeAt(0)
        val start = lines.indexOfFirst { headerKind(it) != null }
        if (start < 0) {
            // "mermaid flowchart TD" on one line.
            val first = lines.firstOrNull()?.trim().orEmpty()
            if (first.lowercase().startsWith("mermaid ")) {
                lines[0] = first.substring(8).trim()
                if (headerKind(lines[0]) != null) return lines.dropLastWhile { it.isBlank() }
            }
            return null
        }
        return lines.drop(start).dropLastWhile { it.isBlank() }
    }

    /**
     * The diagram type when [line] is a header: the type word alone, or for flowcharts the word and one
     * direction word. A prose line such as "Graph of the process" is not a header.
     */
    private fun headerKind(line: String): String? {
        val parts = line.trim().trimEnd(';').split(Regex("\\s+"))
        val kind = parts[0].lowercase().takeIf { it in HEADERS } ?: return null
        return when {
            kind in FLOW_HEADERS -> kind.takeIf { parts.size <= 2 }
            else -> kind.takeIf { parts.size == 1 }
        }
    }

    private fun flowchart(header: String, body: List<String>): MermaidCheck {
        val parts = header.split(Regex("\\s+"))
        val keyword = parts[0].lowercase()
        if (keyword != "flowchart" && keyword != "graph") return MermaidCheck.Invalid("Unknown header.")
        val direction = parts.getOrNull(1)?.uppercase()
        val newHeader = when {
            direction == null -> "${parts[0]} TD"
            direction in DIRECTIONS -> "${parts[0]} $direction"
            else -> return MermaidCheck.Invalid("Unknown flowchart direction '${parts[1]}'. Use TD or LR.")
        }
        val out = mutableListOf(newHeader)
        val nodes = mutableSetOf<String>()
        var edges = 0
        body.forEachIndexed { index, line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val lower = trimmed.lowercase()
            if ((lower == "end" || DIRECTIVES.any { lower.startsWith(it) }) && !lower.startsWith("%%")) {
                out += line
                return@forEachIndexed
            }
            if (lower.startsWith("%%")) return@forEachIndexed
            val scanned = scanLine(line) ?: return MermaidCheck.Invalid("Unbalanced brackets or quotes on line ${index + 2}: $trimmed")
            out += scanned.repaired
            if (scanned.skeleton.any { it in CLOSERS || it in OPENERS.keys || it == '"' }) {
                return MermaidCheck.Invalid("Unbalanced brackets or quotes on line ${index + 2}: $trimmed")
            }
            if (EDGE.containsMatchIn(scanned.skeleton)) edges++
            collectNodes(scanned.skeleton, nodes)
        }
        if (edges == 0) return MermaidCheck.Invalid("A flowchart needs at least one arrow such as A --> B.")
        if (nodes.size > MAX_NODES) return MermaidCheck.Invalid("The diagram has more than $MAX_NODES nodes.")
        return MermaidCheck.Valid(out.joinToString("\n"))
    }

    private fun collectNodes(skeleton: String, nodes: MutableSet<String>) {
        val cleaned = skeleton.replace(Regex("""\|[^|]*\|"""), " ")
        cleaned.split(Regex("""<?-{2,}[>ox-]?|<?={2,}>?|-\.+-?>?|&|-- [^>]*?--"""))
            .forEach { seg -> LEADING_ID.find(seg)?.groupValues?.get(1)?.let { id -> if (id.lowercase() !in setOf("subgraph", "end")) nodes += id } }
    }

    private class Scanned(val repaired: String, val skeleton: String)

    /** Quotes node and edge labels that need it and returns the line with the labels removed. Null when brackets or quotes do not match. */
    private fun scanLine(line: String): Scanned? {
        val out = StringBuilder()
        val skel = StringBuilder()
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '|' -> {
                    val end = line.indexOf('|', i + 1)
                    if (end < 0) return null
                    out.append('|').append(quoteIfNeeded(line.substring(i + 1, end))).append('|')
                    skel.append("||")
                    i = end + 1
                }
                c in OPENERS && i > 0 && (line[i - 1].isLetterOrDigit() || line[i - 1] == '_') -> {
                    val node = readNode(line, i) ?: return null
                    out.append(node.text)
                    i = node.next
                }
                c == '"' -> {
                    val end = line.indexOf('"', i + 1)
                    if (end < 0) return null
                    out.append(line, i, end + 1)
                    i = end + 1
                }
                else -> {
                    out.append(c)
                    skel.append(c)
                    i++
                }
            }
        }
        return Scanned(out.toString(), skel.toString())
    }

    private class Node(val text: String, val next: Int)

    private fun readNode(line: String, open: Int): Node? {
        val c = line[open]
        val quoted = Regex("""^([(\[{]?)\s*"""").find(line.substring(open + 1))
        if (quoted != null) {
            val qStart = open + 1 + quoted.range.last
            val qEnd = line.indexOf('"', qStart + 1)
            if (qEnd < 0) return null
            var j = qEnd + 1
            while (j < line.length && line[j] in CLOSERS) j++
            if (j == qEnd + 1) return null
            return Node(line.substring(open, j), j)
        }
        val closer = OPENERS.getValue(c)
        var depth = 0
        var end = -1
        for (j in open until line.length) {
            if (line[j] == c) depth++
            if (line[j] == closer) {
                depth--
                if (depth == 0) {
                    end = j
                    break
                }
            }
        }
        if (end < 0) return null
        var inner = line.substring(open + 1, end)
        var prefix = c.toString()
        var suffix = closer.toString()
        val second = inner.firstOrNull()
        if (second != null && second in OPENERS && inner.length >= 2 && inner.last() == OPENERS.getValue(second) && balanced(inner.substring(1, inner.length - 1))) {
            prefix += second
            suffix = OPENERS.getValue(second) + suffix
            inner = inner.substring(1, inner.length - 1)
        }
        return Node(prefix + quoteIfNeeded(inner) + suffix, end + 1)
    }

    private fun balanced(text: String): Boolean {
        var depth = 0
        for (ch in text) {
            if (ch in OPENERS) depth++
            if (ch in CLOSERS) depth--
            if (depth < 0) return false
        }
        return depth == 0
    }

    private fun quoteIfNeeded(label: String): String {
        val text = label.trim()
        if (text.isEmpty()) return text
        val needs = text.any { it in "()[]{}:;#<>|%@\"" || it.code > 127 }
        return if (needs) "\"" + text.replace('"', '\'') + "\"" else text
    }

    private fun other(kind: String, header: String, body: List<String>): MermaidCheck {
        val content = body.filter { it.isNotBlank() && !it.trim().startsWith("%%") }
        if (content.any { line -> line.count { it == '"' } % 2 != 0 }) return MermaidCheck.Invalid("Unbalanced quotes.")
        val all = content.joinToString("\n")
        // ER and class syntax use unpaired symbols such as "||--o{".
        val pairedBrackets = kind != "erdiagram" && kind != "classdiagram"
        if (pairedBrackets && !bracketsBalanced(all)) return MermaidCheck.Invalid("Unbalanced brackets.")
        when (kind) {
            "sequencediagram" -> if (content.none { SEQUENCE_EDGE.containsMatchIn(it.substringBefore(':')) }) {
                return MermaidCheck.Invalid("A sequence diagram needs at least one message such as A->>B: text.")
            }
            "mindmap" -> if (content.size < 2) return MermaidCheck.Invalid("A mind map needs a root and at least one branch.")
        }
        return MermaidCheck.Valid((listOf(header.trim()) + body.filter { it.isNotBlank() }).joinToString("\n"))
    }

    /** Brackets inside quotes do not count. */
    private fun bracketsBalanced(text: String): Boolean {
        val stack = ArrayDeque<Char>()
        var inQuote = false
        for (ch in text) {
            if (ch == '"') inQuote = !inQuote
            if (inQuote) continue
            if (ch in OPENERS) stack.addLast(OPENERS.getValue(ch))
            if (ch in CLOSERS && stack.removeLastOrNull() != ch) return false
        }
        return stack.isEmpty() && !inQuote
    }
}
