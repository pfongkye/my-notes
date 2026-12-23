package dev.pfongkye.ideas.ai

/**
 * Small models sometimes repeat the instructions of the transcription prompt instead of, or around, the words they heard
 * ("Transcribe the speech in this audio clip verbatim. The speech is in Japanese..."). [strip] removes those sentences so
 * they never reach a form field. When nothing else is left the transcript is empty, which callers treat as "nothing heard".
 */
object PromptEcho {
    private val PATTERNS = listOf(
        """transcribe the (?:speech in this audio clip|attached audio recording|audio)(?:\s+verbatim)?\s*[.:]?""",
        """the speech is in\s+[\p{L}-]+(?:\s*\([\w-]+\))?\s*[.…]*""",
        """rules\s*:""",
        """(?:output|return) only the transcript text[^\n.]*\.?""",
        """no commentary, no title[^\n.]*\.?""",
        """write the words in the language they are spoken[^\n.]*\.?""",
        """do not translate\.?""",
        """never translate\.?""",
        """do not summari[sz]e or correct the content\.?""",
        """expected language\s*:[^\n.]*\.?""",
        """language hint[^\n]*""",
        """if it is "auto", detect the spoken language yourself\.?""",
        """(?:use|add) normal punctuation[^\n.]*\.?""",
        """if the (?:clip|recording) contains no speech[^\n.]*\.?""",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    fun strip(text: String): String {
        var out = text
        for (p in PATTERNS) out = out.replace(p, " ")
        if (out == text) return text
        return out.lines().map { it.replace(Regex("""[ \t]+"""), " ").trim() }.filter { line -> line.any { it.isLetterOrDigit() } }.joinToString("\n")
            .trim().trimStart('-', '*', ',', ';', ':', ' ').trim()
    }
}
