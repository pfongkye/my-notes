package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.data.CardKind
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskDraftParserTest {
    private val paris = ZoneId.of("Europe/Paris")
    private val at = ZonedDateTime.of(2025, 6, 3, 15, 20, 0, 0, paris).toInstant()

    private fun content(kind: CardKind = CardKind.TODO) = CaptureContent("t", "en", kind = kind, capturedAt = at.toEpochMilli(), zone = paris.id)

    private fun parse(tasksJson: String, extra: String = "", kind: CardKind = CardKind.TODO, allowTruncated: Boolean = false) = IdeaDraftParser.parse(
        """{"title":"Errands","summary":"s","body_md":"- a","tags":[],"open_questions":[]$tasksJson$extra}""",
        allowTruncated,
        content(kind),
    )

    private fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(paris).toLocalDateTime()

    @Test
    fun readsTasksWithDatesResolvedInCode() {
        val d = parse(
            ""","tasks":[{"text":" Call the dentist ","due":"2025-06-04T09:00","due_text":"tomorrow at 9"},""" +
                """{"text":"Send the form","due":"","due_text":"next Tuesday at 3pm"},{"text":"Buy milk","due":"","due_text":""}]""",
        )
        assertEquals(listOf("Call the dentist", "Send the form", "Buy milk"), d.tasks.map { it.text })
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(d.tasks[0].dueAt!!))
        assertTrue(d.tasks[0].dueHasTime)
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 0), local(d.tasks[1].dueAt!!))
        assertNull(d.tasks[2].dueAt)
        assertFalse(d.tasks[2].dueHasTime)
    }

    @Test
    fun aWrongModelDateIsReplacedByThePhraseOrDropped() {
        val d = parse(""","tasks":[{"text":"a","due":"2020-01-01","due_text":"tomorrow"},{"text":"b","due":"2020-01-01","due_text":""}]""")
        assertEquals(LocalDateTime.of(2025, 6, 4, 9, 0), local(d.tasks[0].dueAt!!))
        assertNull(d.tasks[1].dueAt)
    }

    @Test
    fun toleratesSloppyOnDeviceTasks() {
        // Plain strings.
        assertEquals(listOf("a", "b"), parse(""","tasks":["a","- b"]""").tasks.map { it.text })
        // One object instead of an array.
        assertEquals(listOf("solo"), parse(""","tasks":{"text":"solo","due":null}""").tasks.map { it.text })
        // A string of lines.
        assertEquals(listOf("x", "y"), parse(""","tasks":"- x\n- y"""").tasks.map { it.text })
        // Other key names, a missing text, numbers and nulls.
        assertEquals(listOf("t1"), parse(""","tasks":[{"task":"t1"},{"due":"2025-06-04"},{"text":""},null,5,[]]""").tasks.map { it.text })
        // Missing or null tasks, wrong types.
        assertTrue(parse("").tasks.isEmpty())
        assertTrue(parse(""","tasks":null""").tasks.isEmpty())
        assertTrue(parse(""","tasks":42""").tasks.isEmpty())
        assertTrue(parse(""","tasks":true""").tasks.isEmpty())
    }

    @Test
    fun capsTasksAtThirty() {
        val many = (1..45).joinToString(",") { """{"text":"t$it","due":"","due_text":""}""" }
        assertEquals(30, parse(""","tasks":[$many]""").tasks.size)
    }

    @Test
    fun anIdeaNeverGetsTasksOrAnEvent() {
        val d = parse(""","tasks":[{"text":"a","due":"","due_text":""}],"event":{"start":"2025-06-10T10:00","end":"","all_day":false,"text":""}""", kind = CardKind.IDEA)
        assertTrue(d.tasks.isEmpty())
        assertNull(d.event)
        // No content at all behaves like an idea, as for every existing caller.
        assertTrue(IdeaDraftParser.parse(DRAFT_JSON).tasks.isEmpty())
    }

    @Test
    fun readsAnEvent() {
        val d = parse(
            "",
            ""","event":{"start":"2025-06-10T14:00","end":"2025-06-10T15:30","all_day":false,"text":"Meeting with Paul"}""",
            kind = CardKind.NOTE,
        )
        val e = d.event!!
        assertEquals(LocalDateTime.of(2025, 6, 10, 14, 0), local(e.startAt))
        assertEquals(LocalDateTime.of(2025, 6, 10, 15, 30), local(e.endAt!!))
        assertFalse(e.allDay)
        assertEquals("Meeting with Paul", e.text)
    }

    @Test
    fun anEventWithADateOnlyIsAllDayAndABadEventIsIgnored() {
        val day = parse("", ""","event":{"start":"2025-06-12","end":"","all_day":"false","text":""}""").event!!
        assertTrue(day.allDay)
        assertNull(day.endAt)
        assertNull(day.text)
        assertTrue(parse("", ""","event":{"start":"","end":"","all_day":false,"text":""}""").event == null)
        assertTrue(parse("", ""","event":{"start":"someday"}""").event == null)
        assertTrue(parse("", ""","event":"on Friday"""").event == null)
        assertTrue(parse("", ""","event":null""").event == null)
        // An end before the start is dropped.
        val e = parse("", ""","event":{"start":"2025-06-10T14:00","end":"2025-06-10T13:00"}""").event!!
        assertNull(e.endAt)
    }

    @Test
    fun aCutOffReplyKeepsTheTasksThatWereComplete() {
        val text = """{"title":"Errands","summary":"s","body_md":"- a","tasks":[{"text":"one","due":"","due_text":""},{"text":"tw"""
        val d = IdeaDraftParser.parse(text, allowTruncated = true, content = content())
        assertTrue(d.truncated)
        assertEquals("one", d.tasks.first().text)
    }

    @Test
    fun aFencedReplyWithTasksParses() {
        val text = "Sure!\n```json\n" +
            """{"title":"T","summary":"","body_md":"b","tags":[],"open_questions":[],"tasks":[{"text":"x","due":"2025-06-05","due_text":""}],"event":{"start":"","end":"","all_day":false,"text":""}}""" +
            "\n```"
        val d = IdeaDraftParser.parse(text, content = content())
        assertEquals(listOf("x"), d.tasks.map { it.text })
        assertNull(d.event)
        assertEquals(LocalDateTime.of(2025, 6, 5, 9, 0), local(d.tasks[0].dueAt!!))
    }

    @Test
    fun aReplyWithoutTasksIsAPlainCardAndTitleRulesStay() {
        val d = IdeaDraftParser.parse(DRAFT_JSON, content = content())
        assertEquals("Solar bench", d.title)
        assertTrue(d.tasks.isEmpty())
        assertNull(d.event)
        try {
            IdeaDraftParser.parse("""{"title":"","body_md":"","tasks":[{"text":"a"}]}""", content = content())
            org.junit.Assert.fail("expected InvalidOutput")
        } catch (_: AiException.InvalidOutput) {
        }
    }

    @Test
    fun schemaV3IsValidForOpenAiStrictMode() {
        val schema = IdeaDraftParser.schemaV3
        assertStrict(schema)
        val props = schema["properties"]!!.jsonObject
        assertEquals(
            setOf("title", "summary", "body_md", "tags", "open_questions", "tasks", "event"),
            props.keys,
        )
        assertStrict(props["tasks"]!!.jsonObject["items"]!!.jsonObject)
        assertEquals(setOf("text", "due", "due_text"), props["tasks"]!!.jsonObject["items"]!!.jsonObject["properties"]!!.jsonObject.keys)
        assertStrict(props["event"]!!.jsonObject)
        assertEquals("boolean", props["event"]!!.jsonObject["properties"]!!.jsonObject["all_day"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        // The old schema is untouched and idea captures keep it.
        assertEquals(5, IdeaDraftParser.schema["required"]!!.jsonArray.size)
        assertEquals(IdeaDraftParser.schema, IdeaDraftParser.schemaFor(CardKind.IDEA))
        assertEquals(schema, IdeaDraftParser.schemaFor(CardKind.TODO))
        assertEquals(schema, IdeaDraftParser.schemaFor(CardKind.NOTE))
    }

    private fun assertStrict(obj: JsonObject) {
        val props = obj["properties"]!!.jsonObject.keys
        val required = (obj["required"] as JsonArray).map { it.jsonPrimitive.content }.toSet()
        assertEquals(props, required)
        assertEquals("false", obj["additionalProperties"]!!.jsonPrimitive.content)
        assertNotNull(obj["type"])
    }

    @Test
    fun theContextHeaderIsOnlyForTodoAndNote() {
        assertEquals("t", CaptureContent("t", null).toPromptText())
        assertEquals("t", CaptureContent("t", null, kind = CardKind.IDEA, capturedAt = at.toEpochMilli(), zone = paris.id).toPromptText())
        assertEquals(
            "Capture date: 2025-06-03 15:20 (Tuesday), time zone Europe/Paris\n\nt",
            content(CardKind.TODO).toPromptText(),
        )
        assertTrue(content(CardKind.NOTE).copy(documents = listOf("doc")).toPromptText().startsWith("Capture date: "))
    }
}
