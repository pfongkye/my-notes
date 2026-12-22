package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageContentParser
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import dev.pfongkye.ideas.ai.pipeline.ProgressStep
import dev.pfongkye.ideas.ai.pipeline.reportProgress
import dev.pfongkye.ideas.draw.DrawingFiles
import dev.pfongkye.ideas.draw.StrokeRecordCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads images and PDFs with an installed Gemma model through LiteRT-LM, in two passes on one engine.
 *
 * Pass A reads the text of every page as plain lines. Pass B asks for Mermaid only, as plain text, and runs
 * for the first page only (never for later PDF pages), when pass A found at least [MIN_LABELS] short label
 * lines or little text at all, or the picture is a drawing made in the app. The decision goes to [diagnostics]. The labels of pass A, plus the typed text boxes stored
 * next to an in-app drawing, are the node labels the model may use. The answer goes through
 * [MermaidValidator]. When it is invalid, pass B runs once more with the validation error. When it is still
 * invalid no diagram is stored and [ImageContent.diagramFailed] says so. The answer NONE means no diagram.
 * The text pass throws nothing for odd replies. No fallback to a cloud provider.
 */
class OnDeviceImageReader(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
    private val prompts: PromptLoader,
    /** The image-reading model the user chose in Settings, or null for automatic. */
    private val chosenModelId: () -> String? = { null },
    /** Receives one line saying why the diagram pass ran or was skipped, for the device log. */
    private val diagnostics: (String) -> Unit = {},
    /** How many PDF pages to read, from Settings. */
    private val maxPdfPages: () -> Int = { ImageSizing.MAX_PDF_PAGES },
    private val preparer: ImagePreparer,
) : ImageReader {
    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        val model = OnDeviceModelPolicy.pickImageModel(catalogue, chosenModelId(), store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.IMAGE_READING)
        val textPrompt = prompts.load(PromptNames.READ_TEXT_ON_DEVICE).render(mapOf("language" to (lang ?: "auto")))
        val prepared = withContext(Dispatchers.IO) { guarded { preparer.prepare(file, mimeType, maxPdfPages()) } }
        val drawingLabels = withContext(Dispatchers.IO) { drawingLabels(file) }
        var pageNotices = emptyList<String>()
        val result = runtime.withEngine(store.installedFile(model)) { engine ->
            // A page the model fails on is reported and the other pages are kept. The capture fails only when no page was read.
            val failedPages = prepared.unrenderable.toMutableList()
            var firstFailure: AiException? = null
            val texts = mutableListOf<String>()
            var firstRead: ByteArray? = null
            // Page 1 is the one the diagram pass looks at, so it stays first in [texts] when it was read.
            prepared.pages.forEachIndexed { index, page ->
                currentCoroutineContext().ensureActive()
                reportProgress(ProgressStep.ReadingPage(index + 1, prepared.pages.size))
                try {
                    texts += ImageContentParser.parsePlainText(guarded { engine.readImage(page, textPrompt) })
                    if (firstRead == null) firstRead = page
                } catch (e: AiException) {
                    // A retryable failure (low memory, engine busy) is not a property of the page. Fail the run so Retry reads again.
                    if (prepared.plan.read == 1 || e.retryable) throw e
                    firstFailure = firstFailure ?: e
                    failedPages += prepared.pageNumbers[index]
                    diagnostics("Page ${prepared.pageNumbers[index]} could not be read (${e.javaClass.simpleName})")
                }
            }
            if (texts.isEmpty() && prepared.pages.isNotEmpty()) throw firstFailure ?: AiException.UnsupportedFile(mimeType)
            if (failedPages.isNotEmpty()) pageNotices = failedPages.sorted().map { PageNotice.unreadable(it, lang) }
            val labels = (drawingLabels.orEmpty() + labelLines(texts.firstOrNull().orEmpty())).distinct().take(MAX_LABELS)
            val first = firstRead
            val shortLabels = labels.count { it.length <= MAX_LABEL_CHARS }
            val pageText = texts.firstOrNull().orEmpty().length
            val reason = when {
                first == null -> null
                drawingLabels != null -> "drawing"
                shortLabels >= MIN_LABELS -> "labels"
                // A sketch can be read as one long line or nothing at all, so little text still gets a try.
                pageText <= LITTLE_TEXT_CHARS -> "little text"
                else -> null
            }
            diagnostics("Diagram pass " + (reason?.let { "runs ($it)" } ?: "skipped") + ": $shortLabels short labels, $pageText characters on page 1")
            val diagram =
                if (first != null && reason != null) {
                    buildDiagram(engine, first, labels, isDrawing = drawingLabels != null, looksLikeDiagram = shortLabels >= MIN_LABELS)
                } else {
                    DiagramResult(null, failed = false)
                }
            texts.toList() to diagram
        }
        val (texts, diagram) = result
        val text = (texts + listOfNotNull(prepared.plan.note()) + pageNotices).filter { it.isNotBlank() }.joinToString("\n\n")
        return ImageContent(text, diagram.mermaid, ON_DEVICE_PROVIDER, model.id, diagram.failed)
    }

    private class DiagramResult(val mermaid: String?, val failed: Boolean)

    /**
     * [looksLikeDiagram] is false when pass B ran only because the page had little text. A reply that is NONE or
     * that never validates then says nothing about the user's picture, so no failure is reported for it.
     */
    private suspend fun buildDiagram(engine: OnDeviceEngine, page: ByteArray, labels: List<String>, isDrawing: Boolean, looksLikeDiagram: Boolean): DiagramResult {
        reportProgress(ProgressStep.Diagram)
        val reportFailure = isDrawing || looksLikeDiagram
        val labelBlock = if (labels.isEmpty()) "(none)" else labels.joinToString("\n") { "- $it" }
        val template = prompts.load(PromptNames.READ_DIAGRAM_ON_DEVICE)
        val first = ask(engine, page, template.render(mapOf("labels" to labelBlock, "feedback" to "")))
        if (isNone(first)) {
            diagnostics("Diagram reply: NONE")
            return DiagramResult(null, failed = isDrawing)
        }
        val firstCheck = MermaidValidator.check(first)
        if (firstCheck is MermaidCheck.Valid) {
            diagnostics("Diagram reply: valid after 1 attempt")
            return DiagramResult(firstCheck.source, failed = false)
        }
        val reason = (firstCheck as MermaidCheck.Invalid).reason
        val feedback = prompts.load(PromptNames.READ_DIAGRAM_RETRY_ON_DEVICE)
            .render(mapOf("error" to reason, "previous" to first.trim().take(MAX_PREVIOUS_CHARS)))
        val second = ask(engine, page, template.render(mapOf("labels" to labelBlock, "feedback" to feedback)))
        if (isNone(second)) {
            diagnostics("Diagram reply: NONE after retry")
            return DiagramResult(null, failed = reportFailure)
        }
        return when (val check = MermaidValidator.check(second)) {
            is MermaidCheck.Valid -> {
                diagnostics("Diagram reply: valid after 2 attempts")
                DiagramResult(check.source, failed = false)
            }
            is MermaidCheck.Invalid -> {
                diagnostics("Diagram reply: failed after retry")
                DiagramResult(null, failed = reportFailure)
            }
        }
    }

    private suspend fun ask(engine: OnDeviceEngine, page: ByteArray, prompt: String): String {
        currentCoroutineContext().ensureActive()
        return guarded { engine.readImage(page, prompt) }
    }

    /**
     * The typed text boxes of an in-app drawing, one label per line, or null when [file] is not a drawing.
     * An unreadable sidecar still means "a drawing" with no labels.
     */
    private fun drawingLabels(file: File): List<String>? {
        val sidecar = DrawingFiles.strokesOf(file) ?: return null
        val boxes = try {
            StrokeRecordCodec.drawingFromBytes(sidecar.readBytes()).texts
        } catch (_: java.io.IOException) {
            emptyList()
        }
        return boxes.flatMap { it.text.lines() }.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private companion object {
        const val LITTLE_TEXT_CHARS = 120
        const val MIN_LABELS = 2
        const val MAX_LABELS = 30
        const val MAX_LABEL_CHARS = 40
        const val MAX_PREVIOUS_CHARS = 600

        fun labelLines(text: String): List<String> =
            text.lines().map { it.trim().trimStart('-', '*', '\u2022').trim() }
                .filter { it.isNotEmpty() && it.length <= MAX_LABEL_CHARS && !it.equals("[illegible]", ignoreCase = true) }

        fun isNone(reply: String): Boolean {
            val trimmed = reply.trim()
            return trimmed.length <= 20 && trimmed.filter { it.isLetter() }.equals("none", ignoreCase = true)
        }
    }
}
