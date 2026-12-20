package dev.pfongkye.ideas.ai.ondevice

import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ImageContent
import dev.pfongkye.ideas.ai.ImageContentParser
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.PromptNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads images and PDFs with an installed Gemma model through LiteRT-LM. A picture is downscaled and sent as
 * one image. A PDF is rendered page by page, the first [ImageSizing.MAX_PDF_PAGES] pages are read one by one
 * and a note in the text says how many were left out. Invalid JSON for any page throws
 * [AiException.InvalidOutput] (the pipeline retries once). No fallback to a cloud provider.
 */
class OnDeviceImageReader(
    private val catalogue: ModelCatalogue,
    private val store: ModelStore,
    private val runtime: OnDeviceRuntime,
    private val prompts: PromptLoader,
    private val preparer: ImagePreparer,
) : ImageReader {
    override suspend fun read(file: File, mimeType: String, lang: String?): ImageContent {
        val model = OnDeviceModelPolicy.pickModel(catalogue, store::isInstalled)
            ?: throw AiException.ModelNotInstalled(Capability.IMAGE_READING)
        val prompt = prompts.load(PromptNames.READ_IMAGE_ON_DEVICE).render(mapOf("language" to (lang ?: "auto")))
        val prepared = withContext(Dispatchers.IO) { guarded { preparer.prepare(file, mimeType) } }
        val replies = runtime.withEngine(store.installedFile(model)) { engine ->
            prepared.pages.map { page ->
                currentCoroutineContext().ensureActive()
                guarded { engine.readImage(page, prompt) }
            }
        }
        val pages = replies.map { ImageContentParser.parse(it, ON_DEVICE_PROVIDER, model.id) }
        val text = (pages.map { it.text } + listOfNotNull(prepared.plan.note())).filter { it.isNotBlank() }.joinToString("\n\n")
        // Mermaid sources of different pages cannot be joined, so the first diagram is kept.
        return ImageContent(text, pages.firstNotNullOfOrNull { it.mermaid }, ON_DEVICE_PROVIDER, model.id)
    }
}
