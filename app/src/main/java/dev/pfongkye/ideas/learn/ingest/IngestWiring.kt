package dev.pfongkye.ideas.learn.ingest

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.pfongkye.ideas.IdeasApp
import dev.pfongkye.ideas.ai.Answerer
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.ImageReader
import dev.pfongkye.ideas.ai.PromptLoader
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.openrouter.ModelKind
import dev.pfongkye.ideas.ai.gemini.GeminiAnswerer
import dev.pfongkye.ideas.ai.gemini.GeminiImageReader
import dev.pfongkye.ideas.ai.openai.OpenAiAnswerer
import dev.pfongkye.ideas.ai.openai.OpenAiImageReader
import dev.pfongkye.ideas.ai.openrouter.OpenRouterAnswerer
import dev.pfongkye.ideas.ai.openrouter.OpenRouterImageReader
import dev.pfongkye.ideas.capture.CameraFiles
import dev.pfongkye.ideas.data.MediaFiles
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.learn.LearnComponents
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.ui.LearnProfileItem
import dev.pfongkye.ideas.learn.settings.LearnAiConfig
import dev.pfongkye.ideas.learn.settings.LearnAiDecision
import dev.pfongkye.ideas.learn.settings.LearnPrivacy
import dev.pfongkye.ideas.learn.settings.LearnCostEstimate
import dev.pfongkye.ideas.pdf.PdfEngine
import dev.pfongkye.ideas.pdf.PdfImportOutcome
import dev.pfongkye.ideas.pdf.PdfImporter
import dev.pfongkye.ideas.pdf.PlatformPdfEngine
import dev.pfongkye.ideas.ui.rememberAttachActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.UUID

/** What another app shared to Learn: files or images (content URIs) or text. Set by the share receiver, read once by the host. */
data class LearnShare(val uris: List<Uri>, val text: String?)

/** A PDF opened with the platform engine. Android 14 has no text layer, so `text` is empty there and pages are read as scans. */
class EnginePdfPages(private val engine: PdfEngine, private val cacheDir: File) : PdfPages {
    override val pageCount: Int get() = engine.pageCount

    override suspend fun text(page: Int): String = engine.runs(page).joinToString(" ") { it.text }

    override suspend fun renderJpeg(page: Int): File {
        val bitmap: Bitmap = engine.render(page, RENDER_WIDTH_PX)
        val file = File(cacheDir, "learn-page-${UUID.randomUUID()}.jpg")
        try {
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private companion object {
        const val RENDER_WIDTH_PX = 1400
    }
}

/**
 * Model clients for the ingestion steps, built after the gate allowed them. The cloud client uses the Learn keys and a
 * config with `onDeviceOnly = false` only because the gate already decided; `CloudGateway` is still the door.
 */
class AppIngestModels(
    private val learn: LearnComponents,
    private val client: OkHttpClient,
    private val prompts: PromptLoader,
    private val onDeviceAnswerer: Answerer,
    private val onDeviceReader: ImageReader,
) : IngestModels {
    private fun parts(decision: LearnAiDecision.UseCloud): Pair<CloudGateway, LearnAiConfig> {
        val config = LearnAiConfig(onDeviceOnly = false, provider = decision.provider, model = decision.model)
        return CloudGateway(client, config, learn.secrets) to config
    }

    override fun text(decision: LearnAiDecision): Answerer {
        if (decision !is LearnAiDecision.UseCloud) return onDeviceAnswerer
        val (gateway, config) = parts(decision)
        return when (decision.provider) {
            Provider.GEMINI -> GeminiAnswerer(gateway, config)
            Provider.OPENAI -> OpenAiAnswerer(gateway, config)
            Provider.OPENROUTER -> OpenRouterAnswerer(gateway, config)
        }
    }

    override fun reader(decision: LearnAiDecision): ImageReader {
        if (decision !is LearnAiDecision.UseCloud) return onDeviceReader
        val (gateway, config) = parts(decision)
        return when (decision.provider) {
            Provider.GEMINI -> GeminiImageReader(gateway, config, prompts)
            Provider.OPENAI -> OpenAiImageReader(gateway, config, prompts)
            Provider.OPENROUTER -> OpenRouterImageReader(gateway, config, prompts)
        }
    }
}

/**
 * The ingestion service of the running app. The stores are in memory until the integration step maps [SourceStore] and
 * [DraftCardStore] to the Learn tables, so sources and pending cards do not survive a restart yet.
 */
class IngestWiring(private val app: IdeasApp) {
    private val learn = app.container.learn
    val sources = InMemorySourceStore()
    val drafts = InMemoryDraftCardStore()
    private val client = OkHttpClient.Builder().build()

    val service = IngestService(
        gate = LearnIngestGate(learn.gate),
        privacyOf = { profileId ->
            val settings = learn.settings.load(profileId)
            if (settings == null) {
                CloudAllowed.No(dev.pfongkye.ideas.learn.settings.CloudBlockReason.MODULE_ON_DEVICE_ONLY)
            } else {
                LearnPrivacy.resolve(settings.privacy, learn.globalOnDeviceOnly(), settings.cloudConfirmed)
            }
        },
        models = AppIngestModels(learn, client, app.container.learnPrompts, app.container.learnOnDeviceAnswerer, app.container.learnOnDeviceReader),
        prompts = app.container.learnPrompts,
        sources = sources,
        cards = drafts,
        urlFetcher = UrlFetcher(OkHttpFetcher(client)),
        today = { java.time.LocalDate.now().toString() },
    )

    companion object {
        @Volatile private var instance: IngestWiring? = null

        fun of(app: IdeasApp): IngestWiring = instance ?: synchronized(this) { instance ?: IngestWiring(app).also { instance = it } }
    }
}

/** The dollars of the sample document for a model, from the OpenRouter price list when it is cached. Null when unknown. */
private suspend fun estimateCost(app: IdeasApp, provider: Provider, model: String): Double? {
    if (provider != Provider.OPENROUTER) return null
    val cached = app.container.openRouterModels.cached(ModelKind.TEXT)?.models?.firstOrNull { it.id == model } ?: return null
    return LearnCostEstimate.forSampleDocument(cached.promptPrice, cached.completionPrice)
}

/**
 * The "Add a source" flow for the active profile [item]: file picker, camera, URL, text and what another app shared. Every pick ends in
 * the controller, which goes through the gate.
 */
@Composable
fun LearnIngestHost(item: LearnProfileItem, onClose: () -> Unit) {
    val profile = remember(item) { LearnerProfile(item.id, item.name, item.avatar, item.kind, item.level, item.language, 0L) }
    val context = LocalContext.current
    val app = context.applicationContext as IdeasApp
    val wiring = remember { IngestWiring.of(app) }
    val scope = rememberCoroutineScope()
    val controller = remember(profile.id) {
        IngestController(
            wiring.service, profile, wiring.drafts, wiring.sources, app.container.learn.parentGate, scope,
            costOf = { provider, model -> estimateCost(app, provider, model) },
        )
    }
    val state by controller.state.collectAsState()
    val attach = rememberAttachActions { uris -> scope.launch { openUris(context, app, controller, uris) } }
    LaunchedEffect(Unit) {
        val shared = app.container.learnShare.value ?: return@LaunchedEffect
        app.container.learnShare.value = null
        if (shared.uris.isNotEmpty()) openUris(context, app, controller, shared.uris) else shared.text?.let(controller::submitText)
    }
    IngestFlow(
        state,
        IngestActions(
            onBack = onClose,
            onPickFile = attach.pickFiles,
            onCamera = attach.takePhoto,
            onUrl = controller::submitUrl,
            onText = controller::submitText,
            onLicense = controller::setLicense,
            onGenerate = controller::generate,
            onAccept = controller::accept,
            onAcceptAll = controller::acceptAll,
            onReject = controller::reject,
            onEdit = controller::startEdit,
            onSaveEdit = controller::saveEdit,
            onCancelEdit = controller::cancelEdit,
            onConfirmFirstUse = controller::confirmFirstUse,
            onDismissFirstUse = controller::dismissFirstUse,
        ),
    )
}

/** Sends picked or shared items to the controller: one PDF, one text file, or images as pages of one document. */
private suspend fun openUris(context: Context, app: IdeasApp, controller: IngestController, uris: List<Uri>) {
    val first = uris.firstOrNull() ?: return
    val mime = MediaFiles.resolveMime(context, first)
    when (MediaFiles.kindOf(mime)) {
        MediaKind.PDF -> openPdf(context, app, controller, first)
        MediaKind.IMAGE -> {
            val files = withContext(Dispatchers.IO) {
                uris.take(IngestLimits.MAX_IMAGES).mapNotNull { uri ->
                    val type = MediaFiles.resolveMime(context, uri) ?: "image/jpeg"
                    copyToCache(context, uri)?.let { it to type }
                }
            }
            if (files.isEmpty()) return controller.fail(IngestError.FILE_TOO_LARGE)
            controller.submitImages(MediaFiles.displayName(context, first) ?: "Scan", files)
            CameraFiles.clear(context)
        }
        else -> {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(first)?.use { it.readNBytes(IngestLimits.MAX_TEXT_CHARS * 4).toString(Charsets.UTF_8) }
                }.getOrNull()
            }
            if (text == null) controller.fail(IngestError.READ_FAILED) else controller.submitText(text)
        }
    }
}

private suspend fun openPdf(context: Context, app: IdeasApp, controller: IngestController, uri: Uri) {
    val importer = PdfImporter(context, app.container.pdfStore)
    val result = importer.import(uri)
    val id = result.id
    if (result.outcome != PdfImportOutcome.OPENED || id == null) return controller.fail(IngestError.READ_FAILED)
    val name = MediaFiles.displayName(context, uri) ?: "PDF"
    val engine = withContext(Dispatchers.IO) { runCatching { PlatformPdfEngine(app.container.pdfStore.original(id)) }.getOrNull() }
    if (engine == null) {
        app.container.pdfStore.delete(id)
        return controller.fail(IngestError.READ_FAILED)
    }
    // The copy in the forms store only serves extraction. It is removed when the pages were read.
    controller.submitPdf(name, EnginePdfPages(engine, context.cacheDir)) {
        engine.close()
        app.container.pdfStore.delete(id)
    }
}

private fun copyToCache(context: Context, uri: Uri): File? = runCatching {
    val file = File(context.cacheDir, "learn-ingest-${UUID.randomUUID()}")
    context.contentResolver.openInputStream(uri)?.use { input ->
        file.outputStream().use { out ->
            val copied = input.copyTo(out)
            if (copied > IngestLimits.MAX_FILE_BYTES) {
                file.delete()
                return null
            }
        }
    } ?: return null
    file
}.getOrNull()
