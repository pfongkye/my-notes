package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.CaptureContent
import dev.pfongkye.ideas.ai.IdeaDraft
import dev.pfongkye.ideas.ai.IdeaDraftParser
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.Structurer
import dev.pfongkye.ideas.ai.StructuringDiagnostics
import dev.pfongkye.ideas.ai.pipeline.ProgressStep
import dev.pfongkye.ideas.ai.pipeline.reportProgress
import dev.pfongkye.ideas.data.CardKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Structuring with an installed Gemma model through LiteRT-LM. Same card as the cloud structurers. Invalid JSON
 * throws [AiException.InvalidOutput]: the pipeline then retries once and fails the capture. When no model is
 * installed it throws [AiException.ModelNotInstalled]. There is no fallback to a cloud provider.
 */
class OnDeviceStructurer(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
    private val prompts: PromptLoader,
    /** Receives one line without capture content when a reply cannot be read (Logcat in the app). */
    private val diagnostics: (String) -> Unit = {},
) : Structurer {
    /** Notes of the last condensed input, so a retry of the same capture does not run every chunk again. */
    private class CondensedNotes(val body: String, val language: String, val notes: String)

    private var lastNotes: CondensedNotes? = null

    /**
     * A reply cut off mid-card is repaired, then tried once more with the brief prompt and constrained decoding.
     * The retry's card is kept when it is complete, otherwise the first (repaired) card is kept.
     */
    override suspend fun structure(input: CaptureContent): IdeaDraft {
        val (capped, pagesCut) = capDocuments(input)
        val first = run(capped, retry = false)
        if (!first.truncated) return first.flagCut(pagesCut)
        // Any failure of the retry keeps the usable first card.
        val second = try {
            run(capped, retry = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The class name only: the message may quote the capture.
            diagnostics("structuring retry failed (${e.javaClass.simpleName}), keeping the first card")
            return first.flagCut(pagesCut)
        }
        return (if (second.truncated) first else second).flagCut(pagesCut)
    }

    /** A different call: the brief card prompt and at most [RETRY_MAX_INPUT_CHARS] of input. */
    override suspend fun structureRetry(input: CaptureContent): IdeaDraft {
        val (capped, pagesCut) = capDocuments(input)
        return run(capped, retry = true).flagCut(pagesCut)
    }

    private fun IdeaDraft.flagCut(cut: Boolean) = if (cut) copy(truncated = true) else this

    /**
     * Document text beyond [TokenBudget.HARD_MAX_CHARS] in total is cut here, for structuring only: the stored
     * extraction (Raw view) keeps all of it. Lines about unread PDF pages are kept. Returns true when text was cut, so the card is flagged truncated.
     */
    private fun capDocuments(input: CaptureContent): Pair<CaptureContent, Boolean> {
        if (input.copy(diagrams = emptyList()).contentText().length <= TokenBudget.HARD_MAX_CHARS || input.documents.isEmpty()) return input to false
        val others = input.copy(documents = emptyList(), diagrams = emptyList()).contentText().length
        val headers = input.documents.size * DOCUMENT_HEADER_CHARS
        val each = (TokenBudget.HARD_MAX_CHARS - others - headers) / input.documents.size
        if (each <= 0) return input to false
        val notice = UNREAD_NOTICE
        val documents = input.documents.map { doc ->
            if (doc.length <= each) doc else {
                val kept = notice.findAll(doc).map { it.value }.joinToString("\n")
                val room = each - if (kept.isEmpty()) 0 else kept.length + 2
                (cutAtLine(notice.replace(doc, "").trim(), maxOf(room, 0)) + if (kept.isEmpty()) "" else "\n\n$kept")
            }
        }
        return input.copy(documents = documents) to true
    }

    private suspend fun run(input: CaptureContent, retry: Boolean): IdeaDraft {
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.STRUCTURING)
        // Diagrams are never sent to condensing: they are put back after the notes, so the copy rule still applies.
        // The context header of a TODO or NOTE (capture date and zone) is kept out of every size calculation and put back in front at the end.
        val header = input.contextHeader().let { if (it.isEmpty()) "" else "$it\n\n" }
        val body = input.copy(diagrams = emptyList()).contentText()
        if (body.length > TokenBudget.HARD_MAX_CHARS) throw AiException.OnDeviceInputTooLong()
        val full = input.contentText()
        // Only the diagrams, built from the input: they are the end of the prompt text, but not a suffix of [body] when there are no documents.
        val diagrams = input.copy(transcript = "", documents = emptyList()).contentText().trim()
        val prompt = prompts.load(PromptNames.structureOnDevicePrompt(input.kind, retry))
        val language = input.languageHint ?: "auto"
        val normalLimit = TokenBudget.maxInputChars(prompts.load(PromptNames.structureOnDevicePrompt(input.kind, false)).text.length) - header.length
        val limit = if (retry) minOf(RETRY_MAX_INPUT_CHARS, normalLimit) else normalLimit
        var condensed = false
        var cut = false
        val text = when {
            full.length <= limit -> full
            // The first try did not condense, so the second only shortens, as before.
            // The diagrams stay whole, since the prompt says to copy them unchanged.
            retry && full.length <= normalLimit -> {
                cut = true
                val room = limit - diagrams.length - 2
                if (diagrams.isEmpty()) cutAtLine(full, limit)
                else if (room < MIN_NOTES_CHARS) throw AiException.OnDeviceInputTooLong()
                else cutAtLine(body, room) + "\n\n" + diagrams
            }
            else -> {
                val room = limit - diagrams.length - 2
                if (room < MIN_NOTES_CHARS) throw AiException.OnDeviceInputTooLong()
                condensed = true
                val notes = lastNotes?.takeIf { it.body == body && it.language == language }?.let { cutAtLine(it.notes, room) }
                    ?: condense(model, body, language, room).also { lastNotes = CondensedNotes(body, language, it) }
                if (diagrams.isEmpty()) notes else notes + "\n\n" + diagrams
            }
        }
        // The input goes in last, so text that looks like a placeholder is not replaced.
        val message = prompt.render(mapOf("language" to language, "kind" to input.kind.name)).replace("{{input}}", header + text)
        reportProgress(ProgressStep.CreatingCard)
        val reply = runtime.withEngine(store.installedFile(model)) { engine -> guarded { if (retry) constrained(engine, message, input.kind) else engine.generate(message) } }
        val draft = try {
            IdeaDraftParser.parse(reply, allowTruncated = true, content = input)
        } catch (e: AiException.InvalidOutput) {
            val details = StructuringDiagnostics.of(reply, message, text.length, retry)
            diagnostics(details.logLine())
            throw AiException.InvalidOutput(e.message.orEmpty(), details)
        }
        return draft.copy(promptVersion = prompt.version, truncated = draft.truncated || cut, condensed = condensed)
    }

    /**
     * A short plain-text note per chunk of [body], joined, at most [room] characters. The notice about PDF pages
     * that were not read is kept word for word, since a note could drop it. One engine load serves every chunk.
     */
    private suspend fun condense(model: CatalogueModel, body: String, language: String, room: Int): String {
        val template = prompts.load(PromptNames.CONDENSE_ON_DEVICE)
        val notice = UNREAD_NOTICE
        val kept = notice.findAll(body).map { it.value }.toList()
        val chunks = TokenBudget.chunk(notice.replace(body, ""), TokenBudget.chunkChars(template.text.length))
        val keptText = kept.joinToString("\n")
        val notesRoom = room - if (keptText.isEmpty()) 0 else keptText.length + 2
        val perNote = minOf(NOTE_MAX_CHARS, notesRoom / maxOf(1, chunks.size))
        if (perNote < MIN_NOTE_CHARS) throw AiException.OnDeviceInputTooLong()
        val notes = runtime.withEngine(store.installedFile(model)) { engine ->
            chunks.mapIndexed { index, chunk ->
                currentCoroutineContext().ensureActive()
                reportProgress(ProgressStep.Condensing(index + 1, chunks.size))
                val message = template.render(mapOf("language" to language)).replace("{{input}}", chunk)
                cutAtLine(guarded { engine.generate(message) }.trim(), perNote)
            }
        }
        return (notes.filter { it.isNotBlank() } + kept).joinToString("\n\n")
    }

    /**
     * The retry asks the engine for a reply that follows the card schema. When that fails the engine is asked
     * the usual way, so a phone without it does no worse than before.
     */
    private suspend fun constrained(engine: OnDeviceEngine, message: String, kind: CardKind): String =
        try {
            engine.generateJson(message, IdeaDraftParser.schemaFor(kind).toString())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagnostics("constrained decoding failed (${e.javaClass.simpleName}), asking without it")
            engine.generate(message)
        }

    private fun cutAtLine(text: String, max: Int): String {
        val head = text.take(max)
        val at = head.lastIndexOf('\n')
        return if (at > max / 2) head.substring(0, at) else head
    }

    companion object {
        /** The lines the image reader adds about PDF pages it left out or could not read. They are kept word for word. */
        private val UNREAD_NOTICE = Regex("""(?m)^\[(Pages .* not read.*|Page \d+ could not be read.*|La page \d+ n'a pas pu être lue.*)\]$""")
        private const val NOTE_MAX_CHARS = 1_200
        private const val MIN_NOTE_CHARS = 200
        private const val MIN_NOTES_CHARS = 600
        private const val DOCUMENT_HEADER_CHARS = 50

        /** The second try reads this much at most, so the card has room even when the first reply was cut off. */
        const val RETRY_MAX_INPUT_CHARS = 8_000
    }
}

/** Wraps what the native engine throws, so the pipeline sees an [AiException]. */
internal suspend fun <T> guarded(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: AiException) {
    throw e
} catch (e: Exception) {
    throw AiException.Unexpected(e)
}
