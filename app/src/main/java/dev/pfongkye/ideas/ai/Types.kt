package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.data.CardKind
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class Provider {
    GEMINI,
    OPENAI,

    /** A gateway to many models. Reached with an OpenAI-style chat completions request. */
    OPENROUTER,
    ;

    companion object {
        /** The provider stored under [name], or [fallback] for a value this version does not know. */
        fun fromName(name: String?, fallback: Provider = GEMINI): Provider = entries.firstOrNull { it.name == name } ?: fallback
    }
}

enum class Capability {
    SPEECH_TO_TEXT,
    STRUCTURING,
    IMAGE_READING,

    /** Maps what was said to the fields of a PDF form (PDF editor, voice filling). Not a step of a capture. */
    FORM_FILLING,

    /**
     * Turns the text of a card into a vector for search by meaning. Not a step of a capture. It sends the text of
     * every card to the provider when it runs in the cloud, so nothing runs before the user confirmed
     * (see [EmbeddingConsent]).
     */
    EMBEDDINGS,

    /**
     * Answers a question from a few cards (Ask my ideas). Not a step of a capture. In the cloud it sends the question
     * and the text of the retrieved cards, never the whole library, and nothing is sent before the user saw that.
     */
    ANSWERING,
    ;

    companion object {
        /** The steps a capture goes through. Voice filling of a form runs on its own, from the PDF editor. */
        val captureSteps: Set<Capability> = setOf(SPEECH_TO_TEXT, STRUCTURING, IMAGE_READING)
    }
}

/** [provider] is the name of a cloud [Provider], or [ON_DEVICE_PROVIDER] when the device produced it. */
data class Transcript(val text: String, val provider: String, val model: String)

/** Stored as the provider of an extraction made by an on-device model (LiteRT-LM). */
const val ON_DEVICE_PROVIDER = "ON_DEVICE"

/**
 * What reading one image or PDF produced. [mermaid] is set only when the picture is a diagram.
 * [provider] is the name of a cloud [Provider], or [ON_DEVICE_PROVIDER]. [diagramFailed] is true when an
 * on-device model was asked for a diagram and no valid one came out, so the Raw view can say so.
 */
data class ImageContent(
    val text: String,
    val mermaid: String?,
    val provider: String,
    val model: String,
    val diagramFailed: Boolean = false,
)

/**
 * What the structuring step reads. [languageHint] is a BCP-47 tag, or null when unknown.
 * [transcript] is empty for captures without voice. [documents] holds the text read from each
 * image or PDF and any shared text. [diagrams] holds Mermaid sources.
 * [kind] is what the user asked for. For TODO and NOTE the prompt text starts with the capture date, time and time
 * zone ([capturedAt] is epoch ms, [zone] an id such as `Europe/Paris`) so the model can read "next Tuesday".
 */
data class CaptureContent(
    val transcript: String,
    val languageHint: String?,
    val documents: List<String> = emptyList(),
    val diagrams: List<String> = emptyList(),
    val kind: CardKind = CardKind.IDEA,
    val capturedAt: Long = 0L,
    val zone: String = "UTC",
) {
    /** The zone of the capture, UTC when [zone] is not a valid id. */
    fun zoneId(): ZoneId = try {
        ZoneId.of(zone)
    } catch (_: Exception) {
        ZoneId.of("UTC")
    }

    /**
     * The line that tells the model when the capture was made, for TODO and NOTE only. Empty for IDEA, so an idea
     * is structured exactly as before.
     */
    fun contextHeader(): String {
        if (kind == CardKind.IDEA) return ""
        val at = ZonedDateTime.ofInstant(Instant.ofEpochMilli(capturedAt), zoneId())
        val day = at.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH)
        return "Capture date: ${DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).format(at)} ($day), time zone ${zoneId().id}"
    }

    /** The user message for the structuring prompt. A voice-only capture is sent as the bare transcript. */
    fun toPromptText(): String {
        val header = contextHeader()
        return if (header.isEmpty()) contentText() else header + "\n\n" + contentText()
    }

    /** The captured content alone, without the context header. */
    fun contentText(): String {
        if (documents.isEmpty() && diagrams.isEmpty()) return transcript
        return buildString {
            if (transcript.isNotBlank()) append("## Voice transcript\n").append(transcript.trim()).append("\n\n")
            documents.forEachIndexed { i, text -> append("## Text from image or document ${i + 1}\n").append(text.trim()).append("\n\n") }
            diagrams.forEachIndexed { i, src ->
                append("## Diagram ${i + 1} (Mermaid)\n```mermaid\n").append(src.trim()).append("\n```\n\n")
            }
        }.trim()
    }
}

data class IdeaDraft(
    val title: String,
    val summary: String,
    val bodyMd: String,
    val tags: List<String>,
    val openQuestions: List<String>,
    /** Id of the prompt file that produced this draft, for traceability. */
    val promptVersion: String = "",
    /** True when the model's reply or the input was cut short, so the card may be incomplete. */
    val truncated: Boolean = false,
    /** True when a long input was summarised in pieces before structuring, so the card is built from notes. */
    val condensed: Boolean = false,
    /** Tasks the model found, with due dates already resolved. Empty for IDEA and when the reply had none. */
    val tasks: List<TaskDraft> = emptyList(),
    /** An event date the model found. Null for IDEA and when the reply had none. */
    val event: EventDraft? = null,
)

/** One suggested task. [dueAt] is epoch ms UTC. A date without a time is stored at 09:00 local and has [dueHasTime] false. */
data class TaskDraft(val text: String, val dueAt: Long?, val dueHasTime: Boolean)

/** A suggested event date, epoch ms UTC. [endAt] is null when the model gave no end. */
data class EventDraft(val startAt: Long, val endAt: Long?, val allDay: Boolean, val text: String? = null)

interface SpeechToText {
    suspend fun transcribe(audio: File, lang: String?): Transcript
}

interface ImageReader {
    /** Reads an image or a PDF. [mimeType] is the MIME type of [file]; [lang] is a BCP-47 hint or null. */
    suspend fun read(file: File, mimeType: String, lang: String?): ImageContent
}

interface Structurer {
    suspend fun structure(input: CaptureContent): IdeaDraft

    /**
     * The second try after [AiException.InvalidOutput]. Providers that return schema-constrained JSON repeat the
     * same call. The on-device structurer asks for a shorter card from a shorter input.
     */
    suspend fun structureRetry(input: CaptureContent): IdeaDraft = structure(input)
}
