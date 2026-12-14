package dev.pfongkye.ideas.ui

/**
 * Display-time removal of fenced mermaid blocks from a card body, used when the diagram is already
 * shown by the diagram viewer. The stored body is never changed.
 */
internal object MermaidFences {
    private val open = Regex("""^ {0,3}(`{3,}|~{3,})[ \t]*([A-Za-z0-9_-]*)[^`]*$""")

    /**
     * Removes closed ```mermaid / ~~~mermaid blocks (the language is case-insensitive) whose code
     * equals one of [diagrams] (ignoring surrounding whitespace), because only those are drawn by the
     * viewer. Other fences, fences nested in another fenced block and unterminated mermaid fences are
     * left as they are, so no text is hidden by accident.
     */
    fun strip(body: String, diagrams: List<String>): String {
        if (diagrams.isEmpty() || !body.contains("mermaid", ignoreCase = true)) return body
        val shown = diagrams.map { it.trim() }.toSet()
        val lines = body.split("\n")
        val kept = ArrayList<String>(lines.size)
        var removed = false
        var i = 0
        while (i < lines.size) {
            val m = open.matchEntire(lines[i].trimEnd('\r'))
            if (m != null) {
                val fence = m.groupValues[1]
                val close = Regex("^ {0,3}" + Regex.escape(fence[0].toString()) + "{" + fence.length + ",}[ \\t]*$")
                var j = i + 1
                while (j < lines.size && !close.matches(lines[j].trimEnd('\r'))) j++
                if (j < lines.size) {
                    val isShown = m.groupValues[2].equals("mermaid", ignoreCase = true) &&
                        lines.subList(i + 1, j).joinToString("\n") { it.trimEnd('\r') }.trim() in shown
                    if (isShown) {
                        removed = true
                    } else {
                        for (k in i..j) kept.add(lines[k])
                    }
                    i = j + 1
                    continue
                }
            }
            kept.add(lines[i])
            i++
        }
        if (!removed) return body
        return kept.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
