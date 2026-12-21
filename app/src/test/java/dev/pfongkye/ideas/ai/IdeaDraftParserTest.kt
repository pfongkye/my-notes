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

    // Typical replies of a small on-device model.

    @Test
    fun acceptsACodeFenceAndTextAroundTheObject() {
        val reply = "Sure! Here is the card:\n```json\n$DRAFT_JSON\n```\nHope it helps."
        assertEquals("Solar bench", IdeaDraftParser.parse(reply).title)
        assertEquals("Solar bench", IdeaDraftParser.parse("```\n$DRAFT_JSON\n```").title)
    }

    @Test
    fun acceptsRawLineBreaksInsideStrings() {
        val draft = IdeaDraftParser.parse("{\"title\":\"T\",\"summary\":\"s\",\"body_md\":\"- one\n- two\",\"tags\":[],\"open_questions\":[]}")
        assertEquals("- one\n- two", draft.bodyMd)
    }

    @Test
    fun acceptsUnquotedKeys() {
        val draft = IdeaDraftParser.parse("""{title: "T", summary: "s", body_md: "b", tags: ["a", "b"], open_questions: []}""")
        assertEquals("T", draft.title)
        assertEquals(listOf("a", "b"), draft.tags)
    }

    @Test
    fun acceptsMissingOptionalKeysAndNulls() {
        val draft = IdeaDraftParser.parse("""{"title":"T","body_md":"b","summary":null,"tags":null}""")
        assertEquals("", draft.summary)
        assertTrue(draft.tags.isEmpty())
        assertTrue(draft.openQuestions.isEmpty())
    }

    @Test
    fun acceptsListsWrittenAsStringsAndABodyWrittenAsAList() {
        val draft = IdeaDraftParser.parse(
            """{"title":"T","summary":"s","body_md":["- a","- b"],"tags":"#Solar, urban","open_questions":"Cost?, really?\n- Who pays?"}""",
        )
        assertEquals("- a\n- b", draft.bodyMd)
        assertEquals(listOf("solar", "urban"), draft.tags)
        assertEquals(listOf("Cost?, really?", "Who pays?"), draft.openQuestions)
    }

    @Test
    fun stillRejectsRepliesWithoutAnObjectOrContent() {
        assertInvalid("I could not do that.")
        assertInvalid("[1, 2]")
        assertInvalid("""{"title":"T","body_md":["",""]}""")
        // A reply cut off inside a string is invalid for the cloud, and on-device it is repaired and flagged as truncated.
        val cut = IdeaDraftParser.parse("""{"title":"T","body_md":"b""", allowTruncated = true)
        assertEquals("b", cut.bodyMd)
        assertTrue(cut.truncated)
    }
}
