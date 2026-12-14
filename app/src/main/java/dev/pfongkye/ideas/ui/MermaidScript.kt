package dev.pfongkye.ideas.ui

/**
 * Pure helpers for the Mermaid viewer. The diagram source is untrusted LLM output, so it only ever
 * reaches the page as a JavaScript string literal passed to a fixed function, never concatenated
 * into HTML.
 */
internal object MermaidScript {
    const val PAGE_URL = "https://appassets.androidplatform.net/assets/mermaid/viewer.html"
    const val TITLE_OK = "mermaid:ok"
    const val TITLE_ERROR = "mermaid:error"

    /** Script that asks the bundled page to render [code]. */
    fun renderCall(code: String): String = "renderDiagram(${jsString(code)});"

    /**
     * Quotes [text] as a JavaScript string literal. Besides quotes, backslashes and control
     * characters, it escapes `<`, `>`, `&`, `'`, backticks, `$` and U+2028/U+2029 as \\uXXXX, so the
     * literal is safe in any embedding context (including an inline script).
     */
    fun jsString(text: String): String {
        val out = StringBuilder(text.length + 2)
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' || c == '<' || c == '>' || c == '&' || c == '\'' || c == '`' || c == '$' ||
                    c == '\u2028' || c == '\u2029' || c == '\u007f' -> out.append("\\u%04x".format(c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
        return out.toString()
    }
}
