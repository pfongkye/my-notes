package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the pure parts of the Mermaid viewer. The WebView itself does not render under
 * Robolectric, so rendering is checked on a device.
 */
class MermaidScriptTest {
    @Test
    fun plainCodeIsQuoted() {
        assertEquals("renderDiagram(\"graph TD\\n  A-->B\");".replace("-->", "--\\u003e"), MermaidScript.renderCall("graph TD\n  A-->B"))
    }

    @Test
    fun scriptCloseTagCannotBreakOut() {
        val out = MermaidScript.jsString("</script><script>alert(1)</script>")
        assertFalse(out.contains("<"))
        assertFalse(out.contains(">"))
        assertTrue(out.contains("\\u003c/script\\u003e"))
    }

    @Test
    fun quotesBackticksAndTemplateMarkersAreEscaped() {
        val out = MermaidScript.jsString("a\"b'c`d\${e}\\f")
        assertEquals("\"a\\\"b\\u0027c\\u0060d\\u0024{e}\\\\f\"", out)
    }

    @Test
    fun htmlTagsAndEntitiesAreEscaped() {
        val out = MermaidScript.jsString("<img src=x onerror=alert(1)> &amp;")
        assertFalse(out.contains("<"))
        assertFalse(out.contains("&"))
    }

    @Test
    fun newlinesAndLineSeparatorsAreEscaped() {
        val out = MermaidScript.jsString("a\nb\rc\td\u2028e\u2029f\u0000")
        assertEquals("\"a\\nb\\rc\\td\\u2028e\\u2029f\\u0000\"", out)
        assertFalse(out.contains('\n'))
        assertFalse(out.contains('\u2028'))
    }

    @Test
    fun unicodeIsKept() {
        assertEquals("\"café 日本 😀\"", MermaidScript.jsString("café 日本 😀"))
    }

    @Test
    fun emptyCode() {
        assertEquals("renderDiagram(\"\");", MermaidScript.renderCall(""))
    }
}
