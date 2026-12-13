package dev.pfongkye.ideas.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class IdeaDraftParserTest {
    private fun assertInvalid(text: String) {
        try {
            IdeaDraftParser.parse(text)
            fail("expected InvalidOutput for $text")
        } catch (e: AiException.InvalidOutput) {
            assertTrue(!e.retryable)
        }
    }

    @Test
    fun parsesAndNormalizes() {
        val draft = IdeaDraftParser.parse(DRAFT_JSON)
        assertEquals("Solar bench", draft.title)
        assertEquals("- Charges phones\n- Lights at night", draft.bodyMd)
        assertEquals(listOf("solar", "urban"), draft.tags)
        assertEquals(listOf("Cost?"), draft.openQuestions)
    }

    @Test
    fun capsTagsAtEight() {
        val tags = (1..12).joinToString(",") { "\"t$it\"" }
        val draft = IdeaDraftParser.parse("""{"title":"a","summary":"","body_md":"b","tags":[$tags],"open_questions":[]}""")
        assertEquals(8, draft.tags.size)
    }

    @Test
    fun trimsAndDropsBlankQuestions() {
        val draft = IdeaDraftParser.parse(
            """{"title":"  T  ","summary":" s ","body_md":" b ","tags":[" "],"open_questions":["", "  ", " Why? "]}""",
        )
        assertEquals("T", draft.title)
        assertEquals("s", draft.summary)
        assertEquals("b", draft.bodyMd)
        assertTrue(draft.tags.isEmpty())
        assertEquals(listOf("Why?"), draft.openQuestions)
    }

    @Test
    fun rejectsMissingOrBlankTitleAndBody() {
        assertInvalid("""{"summary":"s","body_md":"b"}""")
        assertInvalid("""{"title":"  ","body_md":"b"}""")
        assertInvalid("""{"title":"t","body_md":""}""")
        assertInvalid("""{"title":"t"}""")
    }

    @Test
    fun rejectsInvalidJson() {
        assertInvalid("not json")
        assertInvalid("")
        assertInvalid("""{"title": 12}""")
    }
}
