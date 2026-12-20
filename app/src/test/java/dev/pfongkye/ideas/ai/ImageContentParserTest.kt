package dev.pfongkye.ideas.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class ImageContentParserTest {
    private fun parse(raw: String) = ImageContentParser.parse(raw, ON_DEVICE_PROVIDER, "m")

    @Test
    fun parsesFencedRepliesWithTextAroundThem() {
        val r = parse("Here you go:\n```json\n{\"text\":\"Hello\",\"mermaid\":\"```mermaid\\nflowchart TD\\n A-->B\\n```\"}\n```")
        assertEquals("Hello", r.text)
        assertEquals("flowchart TD\n A-->B", r.mermaid)
        assertEquals(ON_DEVICE_PROVIDER, r.provider)
    }

    @Test
    fun nullAndBlankAndTheWordNullMeanNoDiagram() {
        assertNull(parse("""{"text":"a","mermaid":null}""").mermaid)
        assertNull(parse("""{"text":"a","mermaid":"  "}""").mermaid)
        assertNull(parse("""{"text":"a","mermaid":"null"}""").mermaid)
        assertNull(parse("""{"text":"a"}""").mermaid)
    }

    @Test
    fun aReplyWithoutTextOrJsonIsInvalid() {
        for (raw in listOf("no json here", """{"mermaid":null}""", """{"text":null}""", "")) {
            try {
                parse(raw)
                fail("expected InvalidOutput for $raw")
            } catch (_: AiException.InvalidOutput) {
            }
        }
    }
}
