package dev.pfongkye.ideas.ai

import java.io.File

enum class Provider { GEMINI, OPENAI }

enum class Capability { SPEECH_TO_TEXT, STRUCTURING }

data class Transcript(val text: String, val provider: Provider, val model: String)

/** What the structuring step reads. [languageHint] is a BCP-47 tag, or null when unknown. */
data class CaptureContent(val transcript: String, val languageHint: String?)

data class IdeaDraft(
    val title: String,
    val summary: String,
    val bodyMd: String,
    val tags: List<String>,
    val openQuestions: List<String>,
    /** Id of the prompt file that produced this draft, for traceability. */
    val promptVersion: String = "",
)

interface SpeechToText {
    suspend fun transcribe(audio: File, lang: String?): Transcript
}

interface Structurer {
    suspend fun structure(input: CaptureContent): IdeaDraft
}
