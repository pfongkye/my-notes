package dev.pfongkye.ideas.ui

import dev.pfongkye.ideas.backup.BackupItem
import dev.pfongkye.ideas.backup.BackupManifest
import dev.pfongkye.ideas.backup.BackupUiState
import dev.pfongkye.ideas.backup.FolderPermission
import dev.pfongkye.ideas.backup.FolderState
import dev.pfongkye.ideas.backup.JobKind
import dev.pfongkye.ideas.backup.JobOutcome
import dev.pfongkye.ideas.backup.JobPhase
import dev.pfongkye.ideas.backup.JobStatus
import dev.pfongkye.ideas.backup.ManifestCounts
import dev.pfongkye.ideas.backup.ManifestFile
import dev.pfongkye.ideas.backup.RecoveryOutcome
import dev.pfongkye.ideas.backup.RecoveryStatus
import dev.pfongkye.ideas.backup.RejectReason
import dev.pfongkye.ideas.backup.RestorePlan
import dev.pfongkye.ideas.backup.RestoreSource
import dev.pfongkye.ideas.backup.SchemaDecision
import dev.pfongkye.ideas.ai.StoredError
import dev.pfongkye.ideas.ai.pipeline.Progress
import dev.pfongkye.ideas.ai.pipeline.ProgressStep
import dev.pfongkye.ideas.ai.pipeline.Where
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import com.github.takahirom.roborazzi.captureRoboImage
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.ondevice.BenchmarkBackend
import dev.pfongkye.ideas.ai.ondevice.BenchmarkResult
import dev.pfongkye.ideas.ai.ondevice.CatalogueModel
import dev.pfongkye.ideas.ai.ondevice.DownloadStatus
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadKeys
import dev.pfongkye.ideas.ai.ondevice.ModelFileState
import dev.pfongkye.ideas.ai.ondevice.ModelRuntime
import dev.pfongkye.ideas.ai.ondevice.ModelTask
import dev.pfongkye.ideas.ai.ondevice.PromptTiming
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import dev.pfongkye.ideas.ai.ondevice.TestCapture
import dev.pfongkye.ideas.ai.ondevice.ChunkTranscript
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionResult
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionState
import dev.pfongkye.ideas.ai.ondevice.ThermalLevel
import dev.pfongkye.ideas.data.CaptureStatus
import dev.pfongkye.ideas.data.CaptureType
import dev.pfongkye.ideas.data.CardEntity
import dev.pfongkye.ideas.data.CardStatus
import dev.pfongkye.ideas.data.LanguageChoice
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.draw.DrawTool
import dev.pfongkye.ideas.modules.AppModule
import dev.pfongkye.ideas.modules.ModuleTabs
import dev.pfongkye.ideas.draw.DrawingState
import dev.pfongkye.ideas.draw.DrawnStroke
import dev.pfongkye.ideas.draw.PendingDrawing
import dev.pfongkye.ideas.pdf.voice.FillTarget
import dev.pfongkye.ideas.pdf.voice.FillValidator
import dev.pfongkye.ideas.pdf.voice.ReviewState
import dev.pfongkye.ideas.pdf.voice.TargetKind
import dev.pfongkye.ideas.pdf.voice.TargetOption
import org.junit.Assume.assumeTrue
import org.junit.Rule
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import org.junit.Test
import dev.pfongkye.ideas.ai.AiException
import dev.pfongkye.ideas.ai.LowMemoryReason
import dev.pfongkye.ideas.ai.StructuringDiagnostics
import dev.pfongkye.ideas.ai.pipeline.CondensedNote
import androidx.compose.ui.platform.LocalConfiguration
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Renders the screens with fake data into docs/pr-screenshots. Skipped unless Gradle is run with
 * -Pscreenshots, because it writes files and is slow.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = 1_780_000_000_000L

    private val cards = listOf(
        CardListItem("1", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.", listOf("sync", "android"), now, CardStatus.INBOX),
        CardListItem("2", "Weekly review ritual", "Ten minutes on Sunday to sort the inbox.", listOf("habits"), now - 86_400_000, CardStatus.KEPT),
    )
    private val pending = listOf(
        CaptureItem("c1", now + 1000, CaptureStatus.QUEUED, null, 42_000, null),
        CaptureItem("c2", now + 2000, CaptureStatus.FAILED, "Provider rejected the API key (HTTP 401)", 65_000, null),
    )
    private val detail = CardDetail(
        card = CardEntity(
            "1", "Offline-first sync for the notes app", "Use a local queue and replay it when the network returns.",
            "Store every edit in a local queue.\n\nReplay the queue in order when connectivity returns, and keep the server copy as a fallback.",
            CardStatus.INBOX, now, now, "", "structure-v1",
        ),
        tags = listOf("android", "sync"),
        questions = listOf("What happens on conflicting edits?", "How long is the queue kept?"),
        edited = emptySet(),
    )
    private val longDetail = detail.copy(
        card = detail.card.copy(title = "Offline-first sync for the notes app with a local queue and replay on reconnect"),
    )
    private val source = CardSource("c1", now, 42_000, null)
    private val settings = SettingsUiState(
        onDeviceOnly = false,
        speechToText = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "gemini-3.8-flash"),
        imageReading = CapabilityState(ProcessingMode.CLOUD, Provider.GEMINI, "gemini-3.8-flash"),
        structuring = CapabilityState(ProcessingMode.CLOUD, Provider.OPENAI, "gpt-5.4-mini"),
        keySaved = mapOf(Provider.GEMINI to true, Provider.OPENAI to false),
    )
    private val noActions = SettingsActions({}, {}, {}, {}, { _, _ -> }, {}, {}, {})

    /** A synthetic picture, so the thumbnails have something to show without bundling a photo. */
    private fun picture(name: String, color: Int): File {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "$name.png")
        if (file.exists()) return file
        val bitmap = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(color)
        val paint = Paint().apply { this.color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 12f }
        canvas.drawRect(80f, 80f, 280f, 200f, paint)
        canvas.drawRect(360f, 80f, 560f, 200f, paint)
        canvas.drawRect(220f, 280f, 420f, 400f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun widePicture(name: String): File {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "$name.png")
        if (file.exists()) return file
        val bitmap = Bitmap.createBitmap(1200, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(250, 245, 225))
        val paint = Paint().apply { color = Color.rgb(30, 30, 30); style = Paint.Style.STROKE; strokeWidth = 8f }
        canvas.drawRect(20f, 90f, 340f, 210f, paint)
        canvas.drawRect(440f, 90f, 760f, 210f, paint)
        canvas.drawRect(860f, 90f, 1180f, 210f, paint)
        canvas.drawLine(340f, 150f, 440f, 150f, paint)
        canvas.drawLine(760f, 150f, 860f, 150f, paint)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private val mermaid = "flowchart TD\n    A[Capture] --> B{Network?}\n    B -- yes --> C[Send to provider]\n    B -- no --> D[Keep in queue]\n    D --> B"

    /** Same as [shoot], on a 360dp wide screen with the font scaled by [fontScale], to check that labels still fit. */
    private fun shootScaled(
        name: String, fontScale: Float, height: Int = 891, openDetails: Boolean = false, content: @Composable () -> Unit,
    ) =
        shoot(name, height, openDetails) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                Box(Modifier.width(360.dp)) { content() }
            }
        }

    /** Same as [shoot], in landscape: [width] by [height] dp with the font scaled by [fontScale]. */
    private fun shootLandscape(name: String, fontScale: Float, width: Int = 800, height: Int = 360, content: @Composable () -> Unit) =
        shoot(name, height, width = width) {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                Box(Modifier.size(width.dp, height.dp)) { content() }
            }
        }

    private fun shoot(name: String, height: Int = 891, openDetails: Boolean = false, width: Int? = null, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-${if (width != null) "w${width}dp-" else ""}h${height}dp")
            compose.setContent { IdeasTheme { content() } }
            // The disclosure state is saved, so the second language can start already open.
            val copy = if (lang == "en") "Copy" else "Copier"
            if (openDetails && compose.onAllNodesWithText(copy).fetchSemanticsNodes().isEmpty()) {
                compose.onNodeWithText(if (lang == "en") "Technical details" else "Détails techniques").performClick()
            }
            compose.onRoot().captureRoboImage(File(dir, "$name-$lang.png").path)
        }
    }

    private val attach = AttachActions({}, {}, {})

    private fun tabs() = ModuleTabs.visible(setOf(AppModule.PDF_FORMS.id))

    @Test
    fun modulesOff() = shootScaled("settings-modules-off", 1.3f, height = 800) {
        ModulesScreen(emptySet(), { _, _ -> }, {})
    }

    @Test
    fun modulesOn() = shootScaled("settings-modules-on", 1.3f, height = 800) {
        ModulesScreen(setOf(AppModule.PDF_FORMS.id), { _, _ -> }, {})
    }

    @Test
    fun notesWithBar() = shootScaled("notes-with-bar", 1.3f, height = 800) {
        ModuleHost(tabs(), AppModule.NOTES, showBar = true, onSelect = {}, notes = {
            LibraryScreen(false, 0, null, cards, pending, null, { QueuedReason.MISSING_KEY }, attach, {}, {}, {}, {}, {}, {}, {})
        }, pdf = {})
    }

    @Test
    fun pdfEmptyWithBar() = shootScaled("pdf-empty-with-bar", 1.3f, height = 800) {
        ModuleHost(tabs(), AppModule.PDF_FORMS, showBar = true, onSelect = {}, notes = {}, pdf = { PdfHomeScreen() })
    }

    @Test
    fun recoveryNotice() = shootScaled("recovery-notice", 1.3f, height = 800) {
        LibraryScreen(
            false, 0, null, emptyList(), emptyList(), null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
            recoveryNotice = RecoveryOutcome(RecoveryStatus.FAILED_KEPT_SAFETY_COPY, "/safety", 48_300_000L),
        )
    }

    @Test
    fun library() = shoot("library") {
        LibraryScreen(
            false, 0, null, cards, pending, null, { QueuedReason.MISSING_KEY }, attach, {}, {}, {}, {}, {}, {}, {},
        )
    }

    @Test
    fun libraryImageCaptures() = shoot("library-image-error") {
        val photo = picture("lib-photo", Color.rgb(40, 90, 160))
        val items = listOf(
            CaptureItem("i1", now + 3000, CaptureStatus.FAILED, "Image reading failed: the file is too large for the provider", null, null, CaptureType.IMAGE, setOf(MediaKind.IMAGE), photo),
            CaptureItem("i2", now + 2000, CaptureStatus.QUEUED, null, 30_000, null, CaptureType.MIXED, setOf(MediaKind.AUDIO, MediaKind.IMAGE), photo),
            CaptureItem("i3", now + 1000, CaptureStatus.PROCESSING, null, null, null, CaptureType.PDF, setOf(MediaKind.PDF)),
        )
        LibraryScreen(
            false, 0, null, emptyList(), items, null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
        )
    }

    @Test
    fun libraryProcessingProgress() = shootScaled("library-processing-progress", 1.3f, height = 1100) {
        val items = listOf(
            CaptureItem("r1", now + 2000, CaptureStatus.PROCESSING, null, null, null, CaptureType.PDF, setOf(MediaKind.PDF)),
            CaptureItem("r2", now + 1000, CaptureStatus.FAILED, StoredError.encode(StoredError.STOPPED), null, null, CaptureType.PDF, setOf(MediaKind.PDF)),
        )
        val progress = mapOf("r1" to Progress(ProgressStep.ReadingPage(2, 6), Where.DEVICE))
        LibraryScreen(
            false, 0, null, emptyList(), items, null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
            progress = progress,
        )
    }

    @Test
    fun libraryLowMemoryFailure() = shootScaled("library-low-memory-failure", 1.3f, height = 1250) {
        val gib = 1024L * 1024 * 1024
        val e4b = AiException.OnDeviceLowMemory("Gemma 4 E4B", (3.2 * gib).toLong(), (3.9 * gib).toLong(), LowMemoryReason.LOW_FREE_MEMORY, "Gemma 4 E2B")
        val e2b = AiException.OnDeviceLowMemory("Gemma 4 E2B", (1.1 * gib).toLong(), (2.2 * gib).toLong(), LowMemoryReason.LOW_FREE_MEMORY)
        val items = listOf(
            CaptureItem("p1", now + 2000, CaptureStatus.FAILED, e4b.toStoredError(), null, null, CaptureType.PDF, setOf(MediaKind.PDF)),
            CaptureItem("p2", now + 1000, CaptureStatus.FAILED, e2b.toStoredError(), null, null, CaptureType.PDF, setOf(MediaKind.PDF)),
        )
        LibraryScreen(
            false, 0, null, emptyList(), items, null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {},
        )
    }

    private fun invalidOutputItems(): List<CaptureItem> {
        val diagnostics = StructuringDiagnostics(
            replyChars = 1480, endsWithBrace = false, estimatedTokensIn = 5200, estimatedTokensOut = 620, inputChars = 15_600,
            head = "{\"title\": \"Quarterly report\", \"summary\": \"Revenue grew\", \"body_md\": \"## Highlights\\n- Revenue up",
            tail = "- Hiring plan for the second half\\n- Risks: supply delays and currency\", \"tags\": [\"finance\", \"rep",
            retry = true,
        )
        val failure = AiException.InvalidOutput("The model reply could not be read", diagnostics)
        return listOf(CaptureItem("p1", now + 1000, CaptureStatus.FAILED, failure.toStoredError(), null, null, CaptureType.PDF, setOf(MediaKind.PDF)))
    }

    private fun invalidOutputLibrary() = @Composable {
        LibraryScreen(false, 0, null, emptyList(), invalidOutputItems(), null, { QueuedReason.WAITING }, attach, {}, {}, {}, {}, {}, {}, {})
    }

    @Test
    fun libraryInvalidOutputClosed() = shootScaled("library-invalid-output-closed", 1.3f, height = 820, content = invalidOutputLibrary())

    @Test
    fun libraryInvalidOutputOpen() =
        shootScaled("library-invalid-output-open", 1.3f, height = 1300, openDetails = true, content = invalidOutputLibrary())

    @Test
    fun cardCondensedNote() = shootScaled("card-condensed-note", 1.3f, height = 1000) {
        val note = CondensedNote.forLanguage(if (LocalConfiguration.current.locales[0].language == "fr") "fr" else "en")
        val body = detail.card.bodyMd + "\n\n" + note
        CardDetailScreen(
            detail.copy(card = detail.card.copy(bodyMd = body)), "So I was thinking about the offline sync...", source, null,
            {}, {}, { _, _ -> }, {}, {},
        )
    }

    @Test
    fun cardWideDrawingThumbnail() = shootScaled("card-wide-thumbnail", 1.3f, height = 1000) {
        val images = listOf(widePicture("wide1"), picture("m1", Color.rgb(40, 90, 160)))
        CardDetailScreen(
            detail, "So I was thinking about the offline sync...", CardSource("c1", now, null, null, images),
            null, {}, {}, { _, _ -> }, {}, {},
        )
    }

    @Test
    fun composerWideThumbnail() = shootScaled("composer-wide-thumbnail", 1.3f, height = 700) {
        val files = listOf(
            Attachment("a", "wide-sketch.png", MediaKind.IMAGE) { widePicture("wide2").inputStream() },
            Attachment("b", "receipt.png", MediaKind.IMAGE) { picture("c2", Color.rgb(160, 80, 40)).inputStream() },
        )
        ComposerScreen(ComposerState(files), attach, {}, {}, {}, {}, {})
    }

    @Test
    fun settingsPdfPages() = shootScaled("settings-pdf-pages", 1.3f, height = 1900) {
        val onDevice = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash")
        val ui = settings.copy(
            imageReading = onDevice, onDeviceModelReady = true, pdfPages = 3,
            imageModels = listOf(ImageModelOption("e2b", "Gemma 4 E2B"), ImageModelOption("e4b", "Gemma 4 E4B")),
        )
        SettingsScreen(ui, false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    @Test
    fun composer() = shoot("composer") {
        val files = listOf(
            Attachment("a", "whiteboard.png", MediaKind.IMAGE) { picture("c1", Color.rgb(40, 90, 160)).inputStream() },
            Attachment("b", "receipt.png", MediaKind.IMAGE) { picture("c2", Color.rgb(160, 80, 40)).inputStream() },
            Attachment("c", "paper.pdf", MediaKind.PDF) { null },
        )
        ComposerScreen(ComposerState(files, voiceDurationMs = 23_000), attach, {}, {}, {}, {}, {})
    }

    @Test
    fun cardMixed() = shoot("card-mixed") {
        val images = listOf(picture("m1", Color.rgb(40, 90, 160)), picture("m2", Color.rgb(160, 80, 40)))
        CardDetailScreen(
            detail, "So I was thinking about the offline sync...", CardSource("c1", now, 42_000, null, images, 1),
            null, {}, {}, { _, _ -> }, {}, {},
            extras = CardExtras(listOf("Local queue\nReplay in order"), emptyList()),
        )
    }

    @Test
    fun cardMixedRaw() = shoot("card-mixed-raw") {
        CardDetailScreen(
            detail, "So I was thinking about the offline sync...", CardSource("c1", now, 42_000, null),
            null, {}, {}, { _, _ -> }, {}, {}, initialView = CardView.RAW,
            extras = CardExtras(listOf("Local queue\nReplay in order", ""), emptyList()),
        )
    }

    @Test
    fun cardDiagram() = shoot("card-diagram", height = 1100) {
        val images = listOf(picture("d1", Color.rgb(40, 120, 90)))
        CardDetailScreen(
            detail.copy(card = detail.card.copy(title = "Sync flow from the whiteboard", summary = "The queue is kept until the network returns.", bodyMd = "")),
            null, CardSource("c1", now, null, null, images), null, {}, {}, { _, _ -> }, {}, {},
            extras = CardExtras(listOf("Capture, Network?, Send to provider, Keep in queue"), listOf(mermaid)),
        )
    }

    @Test
    fun cardStructured() = shoot("card-structured") {
        CardDetailScreen(detail, "So I was thinking about the offline sync...", source, null, {}, {}, { _, _ -> }, {}, {})
    }

    @Test
    fun cardRaw() = shoot("card-raw") {
        CardDetailScreen(
            detail, "So I was thinking about the offline sync, we could keep a local queue and replay it when the network comes back.",
            source, null, {}, {}, { _, _ -> }, {}, {}, initialView = CardView.RAW,
        )
    }

    @Test
    fun cardLongTitleStructured() = shoot("card-structured") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {})
    }

    @Test
    fun cardLongTitleEdit() = shoot("card-edit") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {}, initialEditing = true)
    }

    @Test
    fun cardLongTitleRaw() = shoot("card-raw") {
        CardDetailScreen(longDetail, "So I was thinking...", source, null, {}, {}, { _, _ -> }, {}, {}, initialView = CardView.RAW)
    }

    @Test
    fun settingsScreen() = shoot("settings", height = 1500) {
        SettingsScreen(settings, false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    @Test
    fun drawingLibrary() = shoot("library") {
        LibraryScreen(
            false, 0, null, cards, pending, null, { QueuedReason.MISSING_KEY }, AttachActions({}, {}, {}, {}), {}, {}, {}, {}, {}, {}, {},
        )
    }

    @Test
    fun drawingComposerRecording() = shoot("composer-recording") {
        val sketch = picture("sketch", Color.rgb(250, 250, 250))
        val files = listOf(
            Attachment("a", "drawing.png", MediaKind.IMAGE, PendingDrawing(sketch, File(sketch.parentFile, "sketch.ink"))) { sketch.inputStream() },
        )
        ComposerScreen(ComposerState(files, recording = true), AttachActions({}, {}, {}, {}), {}, {}, {}, {}, {})
    }

    @Test
    fun drawingCardEditAction() = shoot("card-drawing") {
        val image = picture("card-sketch", Color.rgb(250, 250, 250))
        CardDetailScreen(
            detail, null, CardSource("c1", now, null, null, listOf(image), 0, mapOf(image.path to "m1")),
            null, {}, {}, { _, _ -> }, {}, {},
        )
    }

    /**
     * Only the bars of the canvas screen. Ink's native library does not load under Robolectric
     * (UnsatisfiedLinkError), so the drawing surface is an empty white box, not a rendering of Ink.
     */
    @Test
    fun drawingScreenChromeOnly() = shoot("draw-chrome-only") {
        val actions = DrawActions({}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
        DrawScreen(
            DrawingState<DrawnStroke>(), loading = false, saving = false, message = null, actions = actions,
            canvas = { _, _ -> Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White)) },
        )
    }

    private val drawAttach = AttachActions({}, {}, {}, {})

    private fun importLibrary() = @Composable {
        LibraryScreen(false, 0, null, cards, pending, null, { QueuedReason.MISSING_KEY }, drawAttach, {}, {}, {}, {}, {}, {}, {})
    }

    private fun importComposer() = @Composable {
        ComposerScreen(ComposerState(emptyList()), drawAttach, {}, {}, {}, {}, {})
    }

    @Test
    fun importLibraryFont10() = shootScaled("import-library-font1.0", 1.0f, content = importLibrary())

    @Test
    fun importLibraryFont13() = shootScaled("import-library-font1.3", 1.3f, content = importLibrary())

    @Test
    fun importLibraryFont20() = shootScaled("import-library-font2.0", 2.0f, content = importLibrary())

    @Test
    fun importComposerFont10() = shootScaled("import-composer-font1.0", 1.0f, content = importComposer())

    @Test
    fun importComposerFont13() = shootScaled("import-composer-font1.3", 1.3f, content = importComposer())

    @Test
    fun settingsFont13() = shootScaled("settings-font1.3", 1.3f, height = 1800) {
        SettingsScreen(settings, false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    @Test
    fun cardDetailFont13() = shootScaled("card-detail-font1.3", 1.3f) {
        CardDetailScreen(detail, null, source, null, {}, {}, { _, _ -> }, {}, {})
    }

    private val drawActions = DrawActions({}, {}, {}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})
    private val whiteCanvas = @Composable { _: DrawingState<DrawnStroke>, _: DrawActions ->
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.White))
    }

    /** Ink does not load under Robolectric, so the canvas is a white box: only the toolbar with the Text tool is shown. */
    @Test
    fun drawTextToolbar() = shootScaled("draw-text-toolbar", 1.3f) {
        DrawScreen(
            DrawingState<DrawnStroke>().withTool(DrawTool.TEXT), loading = false, saving = false, message = null,
            actions = drawActions, canvas = whiteCanvas,
        )
    }

    /** Text editing state: the toolbar shows the delete action. The text on the canvas is not rendered (needs Ink). */
    @Test
    fun drawTextEditing() = shootScaled("draw-text-editing", 1.3f) {
        DrawScreen(
            DrawingState<DrawnStroke>().withTool(DrawTool.TEXT), loading = false, saving = false, message = null,
            actions = drawActions, editing = TextEdit(1, "Idea", 40f, 80f, 18f, android.graphics.Color.BLACK), canvas = whiteCanvas,
        )
    }

    /** WebView does not render under Robolectric, so the diagram area stays blank. This captures the section layout (title, intro, code, Copy) only. */
    private fun mermaidCard() = @Composable {
        CardDetailScreen(
            detail.copy(card = detail.card.copy(title = "Sync flow from the whiteboard", summary = "The queue is kept until the network returns.", bodyMd = "")),
            null, CardSource("c1", now, null, null, emptyList()), null, {}, {}, { _, _ -> }, {}, {},
            extras = CardExtras(emptyList(), listOf(mermaid)),
        )
    }

    @Test
    fun mermaidSectionFont10() = shootScaled("mermaid-section-font1.0", 1.0f, height = 1100, content = mermaidCard())

    @Test
    fun mermaidSectionFont13() = shootScaled("mermaid-section-font1.3", 1.3f, height = 1300, content = mermaidCard())

    private val gemma = CatalogueModel(
        id = "gemma-3n-e2b", displayName = "Gemma 3n E2B", task = ModelTask.TEXT_IMAGE, runtime = ModelRuntime.LITERT_LM,
        url = "https://example.com/gemma.litertlm", fileName = "gemma.litertlm", approxSizeBytes = 3_100_000_000,
        licenseName = "Gemma Terms of Use", licenseUrl = "https://example.com/gemma-license", licenseGated = true,
        hfTokenRequired = true, minRamGb = 6, benchmarkSupported = true,
    )
    private val gemmaE4b = CatalogueModel(
        id = "gemma-4-e4b-it", displayName = "Gemma 4 E4B", task = ModelTask.TEXT_IMAGE, runtime = ModelRuntime.LITERT_LM,
        url = "https://example.com/e4b.litertlm", fileName = "e4b.litertlm", approxSizeBytes = 3_659_530_240,
        licenseName = "See the model page", licenseUrl = "https://example.com/license",
        minRamGb = 12, benchmarkSupported = true, supportsAudio = true,
    )

    private fun modelRow(
        model: CatalogueModel,
        file: ModelFileState = ModelFileState.NotInstalled,
        download: DownloadStatus = DownloadStatus.Idle,
        accepted: Boolean = false,
        benchmark: BenchmarkResult? = null,
    ) = ModelRow(model, file, download, accepted, benchmark, lacksRam = false)

    private fun modelsState(vararg rows: ModelRow, used: Long = 0, token: Boolean = true) = ModelsUiState(
        rows = rows.toList(), usedBytes = used, freeBytes = 24_600_000_000, totalRamBytes = 8_000_000_000,
        availableRamBytes = 3_400_000_000, thermal = ThermalLevel.LIGHT, tokenSaved = token,
    )

    private val modelsActions = ModelsActions({}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, {}, { _, _ -> }, {}, {})

    private val benchmarkResult = BenchmarkResult(
        modelId = gemma.id, finishedAtEpochMs = now, backend = BenchmarkBackend.GPU, loadTimeMs = 4_200,
        prompts = listOf(
            PromptTiming("fr", 1_100, 96, 14.0),
            PromptTiming("en", 900, 96, 16.0),
        ),
        peakNativeHeapBytes = 2_900_000_000, peakPssBytes = 3_300_000_000, thermalBefore = 0, thermalAfter = 2,
    )

    private fun modelsScreen(state: ModelsUiState) = @Composable { ModelsScreen(state, modelsActions) }

    @Test
    fun modelsNone() = shootScaled(
        "ai-models-none", 1.3f, height = 1450,
        content = modelsScreen(modelsState(modelRow(gemma), modelRow(gemmaE4b), token = false)),
    )

    @Test
    fun modelsDownloading() = shootScaled(
        "ai-models-downloading", 1.3f, height = 1500,
        content = modelsScreen(
            modelsState(
                modelRow(gemma, ModelFileState.Partial(1_240_000_000), DownloadStatus.Running(1_240_000_000, 3_100_000_000), accepted = true),
                modelRow(gemmaE4b),
                used = 1_240_000_000,
            ),
        ),
    )

    @Test
    fun modelsInstalled() = shootScaled(
        "ai-models-installed", 1.3f, height = 1550,
        content = modelsScreen(
            modelsState(
                modelRow(gemma, ModelFileState.Installed(3_100_000_000), accepted = true),
                modelRow(gemmaE4b, ModelFileState.Installed(3_659_530_240)),
                used = 6_759_530_240,
            ),
        ),
    )

    @Test
    fun modelsBenchmarkResult() = shootScaled(
        "ai-models-benchmark", 1.3f, height = 1550,
        content = modelsScreen(
            modelsState(
                modelRow(gemma, ModelFileState.Installed(3_100_000_000), accepted = true, benchmark = benchmarkResult),
                used = 3_100_000_000,
            ),
        ),
    )

    @Test
    fun modelsError() = shootScaled(
        "ai-models-error", 1.3f, height = 1500,
        content = modelsScreen(
            modelsState(
                modelRow(gemma, ModelFileState.Partial(600_000_000), DownloadStatus.Failed(ModelDownloadKeys.ERROR_AUTH), accepted = true),
                modelRow(gemmaE4b, download = DownloadStatus.Failed(ModelDownloadKeys.ERROR_SPACE)),
                used = 600_000_000,
            ),
        ),
    )

    /** Opens the delete confirmation of the first installed model and captures the dialog window. */
    @Test
    fun modelsDeleteConfirmation() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        val state = modelsState(modelRow(gemma, ModelFileState.Installed(3_100_000_000), accepted = true), used = 3_100_000_000)
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-h1100dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.width(360.dp)) { ModelsScreen(state, modelsActions) }
                    }
                }
            }
            val label = if (lang == "en") "Delete model" else "Supprimer le modèle"
            compose.onNodeWithText(label).performClick()
            compose.onNode(isDialog()).captureRoboImage(File(dir, "ai-models-delete-confirm-$lang.png").path)
        }
    }

    private val e2b = gemma.copy(
        id = "gemma-4-e2b-it", displayName = "Gemma 4 E2B", licenseGated = false, hfTokenRequired = false,
        minRamGb = 8, approxSizeBytes = 2_588_147_712, supportsAudio = true,
    )
    private val e4b = e2b.copy(id = "gemma-4-e4b-it", displayName = "Gemma 4 E4B", minRamGb = 12)
    private val testCaptures = listOf(
        TestCapture("v1", now, 94_000),
        TestCapture("v2", now - 86_400_000, 41_000),
        TestCapture("v3", now - 3 * 86_400_000, 12_000),
    )

    private fun testState(transcription: TestTranscriptionState = TestTranscriptionState.Idle, ready: Boolean = true) =
        modelsState(modelRow(e2b, ModelFileState.Installed(2_588_147_712), accepted = true), used = 2_588_147_712).copy(
            testReady = ready, testModels = if (ready) listOf(e2b, e4b) else emptyList(), testCaptures = testCaptures, transcription = transcription,
        )

    @Test
    fun modelsTestPicker() = shootScaled("ai-models-test-picker-font1.3", 1.3f, height = 1800, content = modelsScreen(testState()))

    @Test
    fun modelsTestRunning() = shootScaled(
        "ai-models-test-running-font1.3", 1.3f, height = 2000,
        content = modelsScreen(testState(TestTranscriptionState.Running("v1", 2, 4))),
    )

    private val testDone = TestTranscriptionState.Done(
        TestTranscriptionResult(
            captureId = "v1",
            text = "On pourrait construire un banc solaire dans le parc, puis le peindre en vert avant l'été.",
            elapsedSeconds = 71.4, audioSeconds = 94.0,
            cloudText = "On pourrait construire un banc solaire dans le parc, puis le peindre en vert avant l'été prochain.",
            wer = 0.0625,
            modelId = "gemma-4-e2b-it",
            chunks = listOf(
                ChunkTranscript(0, 0, 27_500, "On pourrait construire un banc solaire dans le parc,", 0, 0),
                ChunkTranscript(1, 26_500, 54_000, "dans le parc, puis le peindre en vert", 3, 54),
                ChunkTranscript(2, 53_000, 94_000, "", 0, null),
            ),
        ),
    )

    @Test
    fun modelsTestResult() = shootScaled(
        "ai-models-test-result-font1.3", 1.3f, height = 2900,
        content = modelsScreen(testState(testDone)),
    )

    /** Only the "Clips sent to the model" block of the test result, cropped to that node. */
    @Test
    fun modelsTestChunks() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-h2900dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.width(360.dp)) { ModelsScreen(testState(testDone), modelsActions) }
                    }
                }
            }
            val title = if (lang == "en") "Clips sent to the model" else "Extraits envoyés au modèle"
            // Crop the full screen from the block title to the end of the content.
            val top = compose.onNodeWithText(title).getBoundsInRoot().top
            val bottom = compose.onNodeWithText(title).onParent().getBoundsInRoot().bottom
            val density = RuntimeEnvironment.getApplication().resources.displayMetrics.density
            val full = compose.onRoot().captureToImage().asAndroidBitmap()
            val y = ((top.value - 8) * density).toInt().coerceAtLeast(0)
            val h = (((bottom.value + 8) * density).toInt().coerceAtMost(full.height) - y)
            val crop = Bitmap.createBitmap(full, 0, y, full.width, h)
            File(dir, "ai-models-test-chunks-font1.3-$lang.png").outputStream().use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun modelsTestNotInstalled() = shootScaled(
        "ai-models-test-no-model-font1.3", 1.3f, height = 1800,
        content = modelsScreen(testState(ready = false)),
    )

    private fun memoryState(totalRam: Long) = testState().let { base ->
        base.copy(
            totalRamBytes = totalRam,
            rows = base.rows.map { it.copy(lacksRam = DeviceInfo.lacksRam(totalRam, it.model.minRamGb, it.benchmark != null)) },
        )
    }

    /** An "8 GB" phone that reports 7.4 GB no longer gets the warning. */
    @Test
    fun modelsMemoryReportedBelowNominal() =
        shootScaled("ai-models-memory-7.4gb-font1.3", 1.3f, height = 1800, content = modelsScreen(memoryState(7_400_000_000)))

    @Test
    fun modelsMemoryTooLow() =
        shootScaled("ai-models-memory-4gb-font1.3", 1.3f, height = 1800, content = modelsScreen(memoryState(4_000_000_000)))

    @Test
    fun settingsOnDeviceSpeechNotInstalled() = shootScaled("settings-on-device-stt-font1.3", 1.3f, height = 2000) {
        SettingsScreen(
            settings.copy(speechToText = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash"), onDeviceSpeechReady = false),
            false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions,
        )
    }

    @Test
    fun settingsOnDeviceSpeechReady() = shootScaled("settings-on-device-stt-ready-font1.3", 1.3f, height = 2000) {
        SettingsScreen(
            settings.copy(speechToText = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash"), onDeviceSpeechReady = true),
            false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions,
        )
    }

    private fun onDeviceAll(speechReady: Boolean, modelReady: Boolean) = settings.copy(
        speechToText = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash"),
        structuring = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash"),
        imageReading = CapabilityState(ProcessingMode.ON_DEVICE, Provider.GEMINI, "gemini-3.8-flash"),
        onDeviceSpeechReady = speechReady,
        onDeviceModelReady = modelReady,
    )

    @Test
    fun settingsOnDeviceStructuringAndImagesInstalled() = shootScaled("settings-on-device-all-installed-font1.3", 1.3f, height = 2600) {
        SettingsScreen(onDeviceAll(true, true).copy(onDeviceOnly = true), false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    @Test
    fun settingsOnDeviceStructuringAndImagesNotInstalled() = shootScaled("settings-on-device-all-not-installed-font1.3", 1.3f, height = 2600) {
        SettingsScreen(onDeviceAll(false, false), false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    // On-device diagram reading: model choice, Relire and the Raw line when no diagram could be built.

    private fun imageModelSettings(choice: String?) = onDeviceAll(true, true).copy(
        imageModels = listOf(ImageModelOption(e2b.id, e2b.displayName), ImageModelOption(e4b.id, e4b.displayName)),
        imageModelChoice = choice,
    )

    @Test
    fun settingsImageModelChoice() = shootScaled("settings-image-model-choice-font1.3", 1.3f, height = 2560) {
        SettingsScreen(imageModelSettings(e4b.id).copy(onDeviceOnly = true), false, null, LanguageChoice.AUTO, LanguageChoice.FR, noActions)
    }

    private val rereadSource get() = CardSource(
        "c1", now, null, null, listOf(picture("r1", Color.rgb(40, 90, 160))), 0, emptyMap(), hasVisualMedia = true,
    )

    @Test
    fun cardRereadButton() = shootScaled("card-reread-font1.3", 1.3f, height = 1100) {
        CardDetailScreen(detail, null, rereadSource, null, {}, {}, { _, _ -> }, {}, {})
    }

    @Test
    fun cardRereadConfirmationEn() = cardRereadConfirmation("en")

    @Test
    fun cardRereadConfirmationFr() = cardRereadConfirmation("fr")

    /** One language per test: a second setContent would keep the first dialog on screen. */
    private fun cardRereadConfirmation(lang: String) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        run {
            RuntimeEnvironment.setQualifiers("+$lang-h1100dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.width(360.dp)) {
                            CardDetailScreen(detail, null, rereadSource, null, {}, {}, { _, _ -> }, {}, {})
                        }
                    }
                }
            }
            compose.onNodeWithText(if (lang == "en") "Read again" else "Relire").performClick()
            compose.onNode(isDialog()).captureRoboImage(File(dir, "card-reread-confirm-font1.3-$lang.png").path)
        }
    }

    @Test
    fun cardRawDiagramFailed() = shootScaled("card-raw-diagram-failed-font1.3", 1.3f, height = 800) {
        CardDetailScreen(
            detail, "So I was thinking about the offline sync...", source, null, {}, {}, { _, _ -> }, {}, {},
            initialView = CardView.RAW,
            extras = CardExtras(listOf("Capture\nNetwork?\nSend to provider"), emptyList(), diagramFailed = true),
        )
    }

    // PDF forms module

    private val pdfDocs = listOf(
        dev.pfongkye.ideas.pdf.PdfDocumentMeta("d1", "Inscription cantine 2026", now, now, 2, dev.pfongkye.ideas.pdf.PdfFormType.ACRO_FORM, filled = true),
        dev.pfongkye.ideas.pdf.PdfDocumentMeta("d2", "Autorisation de sortie scolaire", now - 86_400_000, now - 86_400_000, 1, dev.pfongkye.ideas.pdf.PdfFormType.NONE),
        dev.pfongkye.ideas.pdf.PdfDocumentMeta("d3", "Fiche sanitaire de liaison", now - 5 * 86_400_000, now - 5 * 86_400_000, 3, dev.pfongkye.ideas.pdf.PdfFormType.ACRO_FORM),
    )

    /** A page that looks like a form, drawn at [widthPx] wide for A4 proportions (595 x 842 points). */
    private fun formPage(widthPx: Int): Bitmap {
        val scale = widthPx / 595f
        val bitmap = Bitmap.createBitmap(widthPx, (842 * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val ink = Paint().apply { color = Color.DKGRAY; isAntiAlias = true; textSize = 16f * scale }
        val line = Paint().apply { color = Color.GRAY; style = Paint.Style.STROKE; strokeWidth = scale }
        canvas.drawText("Fiche d'inscription", 40f * scale, 60f * scale, ink.apply { textSize = 22f * scale })
        ink.textSize = 14f * scale
        canvas.drawText("Nom", 40f * scale, 168f * scale, ink)
        canvas.drawRect(120f * scale, 150f * scale, 500f * scale, 178f * scale, line)
        canvas.drawText("Prénom", 40f * scale, 218f * scale, ink)
        canvas.drawRect(120f * scale, 200f * scale, 500f * scale, 228f * scale, line)
        canvas.drawText("Date", 40f * scale, 268f * scale, ink)
        canvas.drawRect(120f * scale, 250f * scale, 300f * scale, 278f * scale, line)
        canvas.drawText("Demi-pension", 40f * scale, 318f * scale, ink)
        canvas.drawRect(150f * scale, 302f * scale, 168f * scale, 320f * scale, line)
        return bitmap
    }

    private val pdfSizes = listOf(dev.pfongkye.ideas.pdf.PageSize(595f, 842f), dev.pfongkye.ideas.pdf.PageSize(595f, 842f))
    private val pdfRender: suspend (Int, Int, Int) -> Bitmap = { _, width, _ -> formPage(width) }

    private val pdfFlatItems = listOf(
        dev.pfongkye.ideas.pdf.TextItem("t1", 0, 124f, 153f, 14f, "Dupont"),
        dev.pfongkye.ideas.pdf.TextItem("t2", 0, 124f, 253f, 14f, "05/03/2026"),
        dev.pfongkye.ideas.pdf.MarkItem("m1", 0, 151f, 302f, 16f, dev.pfongkye.ideas.pdf.MarkKind.TICK),
    )

    private fun pdfField(index: Int, kind: dev.pfongkye.ideas.pdf.FieldKind, l: Float, t: Float, r: Float, b: Float, label: String, text: String = "", options: List<dev.pfongkye.ideas.pdf.FieldOption> = emptyList()) =
        dev.pfongkye.ideas.pdf.FormField(index, 0, kind, dev.pfongkye.ideas.pdf.PageRect(l, t, r, b), label, text = text, options = options)

    private val pdfFields = mapOf(
        0 to listOf(
            pdfField(0, dev.pfongkye.ideas.pdf.FieldKind.TEXT, 120f, 150f, 500f, 178f, "Nom"),
            pdfField(1, dev.pfongkye.ideas.pdf.FieldKind.TEXT, 120f, 200f, 500f, 228f, "Prénom", "Marie"),
            pdfField(2, dev.pfongkye.ideas.pdf.FieldKind.TEXT, 120f, 250f, 300f, 278f, "Date"),
            pdfField(3, dev.pfongkye.ideas.pdf.FieldKind.CHECKBOX, 150f, 302f, 168f, 320f, "Demi-pension"),
        ),
    )

    @Test
    fun pdfHomeWithDocuments() = shootScaled("pdf-home-documents", 1.3f, height = 800) {
        val thumb = picture("pdf-thumb", Color.rgb(235, 235, 235))
        ModuleHost(tabs(), AppModule.PDF_FORMS, showBar = true, onSelect = {}, notes = {}, pdf = {
            PdfHomeScreen(PdfHomeState(pdfDocs, 4_200_000), thumbnail = { thumb })
        })
    }

    @Test
    fun pdfHomeEmpty() = shootScaled("pdf-home-empty", 1.3f, height = 800) {
        ModuleHost(tabs(), AppModule.PDF_FORMS, showBar = true, onSelect = {}, notes = {}, pdf = { PdfHomeScreen(PdfHomeState()) })
    }

    @Test
    fun pdfEditorFlat() = shootScaled("pdf-editor-flat", 1.3f, height = 800) {
        PdfEditorContent(
            EditorUi("Autorisation de sortie scolaire", pdfSizes, items = pdfFlatItems, tool = PdfTool.TEXT, selectedId = "t1", canUndo = true),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorAcroForm() = shootScaled("pdf-editor-acroform", 1.3f, height = 800) {
        PdfEditorContent(
            EditorUi("Inscription cantine 2026", pdfSizes, fields = pdfFields, support = dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport.FIELDS, status = dev.pfongkye.ideas.R.string.pdf_saved),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorXfaMessage() = shootScaled("pdf-editor-xfa", 1.3f, height = 800) {
        PdfEditorContent(
            EditorUi("Formulaire XFA", pdfSizes, support = dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport.XFA),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorOldAndroidMessage() = shootScaled("pdf-editor-old-android", 1.3f, height = 800) {
        PdfEditorContent(
            EditorUi("Inscription cantine 2026", pdfSizes, support = dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport.DEVICE_TOO_OLD),
            EditorActions(render = pdfRender),
        )
    }

    private val pdfUxTitle = "Inscription cantine 2026"
    private val pdfUxFields = dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport.FIELDS

    @Test
    fun pdfEditorUxPortrait() = shootScaled("pdf-editor-portrait-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = pdfFlatItems, fields = pdfFields, support = pdfUxFields, canUndo = true, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorUxHint() = shootScaled("pdf-editor-hint-snackbar-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = pdfFlatItems, fields = pdfFields, support = pdfUxFields),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorUxLandscape() = shootLandscape("pdf-editor-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = pdfFlatItems, fields = pdfFields, support = pdfUxFields, canUndo = true, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorUxSelected() = shootScaled("pdf-editor-selected-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = pdfFlatItems, fields = pdfFields, support = pdfUxFields, selectedId = "t2", canUndo = true, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun pdfEditorUxSelectedLandscape() = shootLandscape("pdf-editor-selected-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = pdfFlatItems, fields = pdfFields, support = pdfUxFields, selectedId = "t1", tool = PdfTool.SIGNATURE, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    /** A flowing scribble in the unit box, standing for a real signature. */
    private fun sampleSignature(id: String, name: String, phase: Float = 0f): dev.pfongkye.ideas.pdf.Signature {
        val points = (0..60).flatMap { i ->
            val t = i / 60f
            val x = 0.05f + 0.9f * t
            val y = 0.55f + 0.3f * kotlin.math.sin(t * 14f + phase) * (1f - t * 0.6f) - 0.25f * t
            listOf(x, y.coerceIn(0.05f, 0.95f))
        }
        val underline = listOf(0.2f, 0.9f, 0.9f, 0.82f)
        return dev.pfongkye.ideas.pdf.Signature(id, name, 3f, listOf(points, underline), 0L)
    }

    private val sampleSignatures = listOf(sampleSignature("s1", "Signature"), sampleSignature("s2", "Paraphe", phase = 2f))

    /** Stands for the Ink canvas, which cannot load its native library here: paints a sample drawing with the page painter. */
    private val padPlaceholder: @Composable () -> Unit = {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            drawIntoCanvas { canvas ->
                val width = size.width * 0.8f
                dev.pfongkye.ideas.pdf.OverlayPainter.drawSignature(
                    canvas.nativeCanvas, sampleSignatures[0], size.width * 0.1f, size.height * 0.68f - width / 3f * 0.85f, width,
                    dev.pfongkye.ideas.pdf.SignatureInk.BLACK.argb, 1f,
                )
            }
        }
    }

    @Test
    fun signaturePad() = shootScaled("signature-pad-font1.3", 1.3f, height = 780) {
        SignaturePadScreen(1, "Signature", {}, {}, {}, {}, padPlaceholder)
    }

    @Test
    fun signaturePadLandscape() = shootLandscape("signature-pad-landscape-font1.3", 1.3f) {
        SignaturePadScreen(1, "Signature", {}, {}, {}, {}, padPlaceholder)
    }

    @Test
    fun signatureManager() = shootScaled("signature-manager-font1.3", 1.3f, height = 780) {
        SignatureManagerScreen(sampleSignatures, {}, {}, { _, _ -> }, {})
    }

    private val placedSignature = dev.pfongkye.ideas.pdf.SignatureItem(
        "sig1", 0, 300f, 296f, 150f, "s1", "Signature", 3f, dev.pfongkye.ideas.pdf.SignatureInk.BLUE,
    )

    @Test
    fun signaturePlacedOnThePage() = shootScaled("signature-placed-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(
                pdfUxTitle, pdfSizes, items = pdfFlatItems + placedSignature, fields = pdfFields, support = pdfUxFields,
                selectedId = "sig1", canUndo = true, showHint = false, signatures = sampleSignatures,
            ),
            EditorActions(render = pdfRender),
        )
    }

    /** Pen strokes are plain data, so they are shown without Ink: a circled option, a crossed out line, a short note. */
    private val penStrokes = run {
        fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float) =
            (0..24).flatMap { i -> val a = i * 2 * Math.PI / 24; listOf((cx + rx * Math.cos(a)).toFloat(), (cy + ry * Math.sin(a)).toFloat()) }
        listOf(
            dev.pfongkye.ideas.pdf.PenStrokeItem("pen1", 0, ellipse(160f, 311f, 28f, 16f), dev.pfongkye.ideas.pdf.PenColor.RED, 1.2f),
            dev.pfongkye.ideas.pdf.PenStrokeItem("pen2", 0, listOf(120f, 262f, 300f, 266f), dev.pfongkye.ideas.pdf.PenColor.BLUE, 3f),
            dev.pfongkye.ideas.pdf.PenStrokeItem(
                "pen3", 0, listOf(130f, 380f, 140f, 360f, 150f, 395f, 162f, 362f, 172f, 392f, 184f, 366f, 200f, 384f, 216f, 372f),
                dev.pfongkye.ideas.pdf.PenColor.BLUE, 1.2f,
            ),
        )
    }

    @Test
    fun penOnThePage() = shootScaled("pen-strokes-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(
                pdfUxTitle, pdfSizes, items = pdfFlatItems + penStrokes, fields = pdfFields, support = pdfUxFields,
                tool = PdfTool.PEN, canUndo = true, showHint = false,
                pen = dev.pfongkye.ideas.pdf.PenSettings(dev.pfongkye.ideas.pdf.PenWidth.THIN, dev.pfongkye.ideas.pdf.PenColor.BLUE),
            ),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun penOnThePageLandscape() = shootLandscape("pen-strokes-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(
                pdfUxTitle, pdfSizes, items = pdfFlatItems + penStrokes, fields = pdfFields, support = pdfUxFields,
                tool = PdfTool.PEN, canUndo = true, showHint = false,
                pen = dev.pfongkye.ideas.pdf.PenSettings(dev.pfongkye.ideas.pdf.PenWidth.THICK, dev.pfongkye.ideas.pdf.PenColor.RED),
            ),
            EditorActions(render = pdfRender),
        )
    }

    /** A dialog is a separate window, so it is captured on its own. One language per test (see [cardRereadConfirmation]). */
    private fun pdfDialogShot(name: String, lang: String, height: Int = 900, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-h${height}dp")
        compose.setContent {
            IdeasTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                    Box(Modifier.width(360.dp)) { content() }
                }
            }
        }
        compose.onNode(isDialog()).captureRoboImage(File(dir, "$name-$lang.png").path)
    }

    @Test fun pdfShareTargetEn() = pdfDialogShot("pdf-share-target", "en") { ShareTargetDialog({}, {}, {}) }
    @Test fun pdfShareTargetFr() = pdfDialogShot("pdf-share-target", "fr") { ShareTargetDialog({}, {}, {}) }

    /**
     * The dialog of a choice field. The text field dialog is not captured: a text field inside a dialog window keeps
     * Compose from ever getting idle under Robolectric, so the test would hang.
     */
    @Test fun pdfFieldDialogEn() = pdfFieldDialog("en")
    @Test fun pdfFieldDialogFr() = pdfFieldDialog("fr")
    private fun pdfFieldDialog(lang: String) = pdfDialogShot("pdf-editor-field-dialog", lang) {
        val classes = listOf("CP", "CE1", "CE2", "CM1", "CM2").mapIndexed { i, label -> dev.pfongkye.ideas.pdf.FieldOption(label, i == 1) }
        PdfEditorContent(
            EditorUi("Inscription cantine 2026", pdfSizes, fields = pdfFields, support = dev.pfongkye.ideas.pdf.PdfApiGate.FormSupport.FIELDS),
            EditorActions(render = pdfRender),
            initialField = pdfField(9, dev.pfongkye.ideas.pdf.FieldKind.CHOICE, 1f, 1f, 5f, 5f, "Classe", options = classes),
        )
    }

    @Test fun pdfDeleteAllEn() = pdfDeleteAll("en")
    @Test fun pdfDeleteAllFr() = pdfDeleteAll("fr")
    private fun pdfDeleteAll(lang: String) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-h1100dp")
        compose.setContent {
            IdeasTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                    Box(Modifier.width(360.dp)) { ModulesScreen(setOf(AppModule.PDF_FORMS.id), { _, _ -> }, {}, pdfBytes = 18_400_000, onDeleteAllPdf = {}) }
                }
            }
        }
        // The settings screen with the button, then the confirmation.
        compose.onRoot().captureRoboImage(File(dir, "pdf-settings-module-$lang.png").path)
        compose.onNodeWithText(if (lang == "en") "Delete all PDF module data" else "Supprimer toutes les données du module PDF").performClick()
        compose.onNode(isDialog()).captureRoboImage(File(dir, "pdf-delete-all-confirm-$lang.png").path)
    }

    @Test fun pdfDeleteOneEn() = pdfDeleteOne("en")
    @Test fun pdfDeleteOneFr() = pdfDeleteOne("fr")
    private fun pdfDeleteOne(lang: String) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        RuntimeEnvironment.setQualifiers("+$lang-h900dp")
        compose.setContent {
            IdeasTheme {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                    Box(Modifier.width(360.dp)) { PdfHomeScreen(PdfHomeState(pdfDocs, 4_200_000), thumbnail = { File("") }) }
                }
            }
        }
        compose.onAllNodesWithText(if (lang == "en") "Delete" else "Supprimer")[0].performClick()
        compose.onNode(isDialog()).captureRoboImage(File(dir, "pdf-delete-one-confirm-$lang.png").path)
    }

    /**
     * The dialogs of "Remplir en parlant", each captured on its own (a dialog is a separate window) in English and French,
     * at 360 dp wide with the font at 1.3, then in landscape (800 by 360 dp) with the same font.
     */
    /** [landscapeScrollTo]: the index of the list item to scroll to in landscape, where the sheet shows only a few lines. */
    private fun vfDialog(name: String, landscapeScrollTo: Int? = null, content: @Composable () -> Unit) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        for ((suffix, qualifier) in listOf("" to "w360dp-h780dp", "-landscape" to "w800dp-h360dp")) {
            for (lang in listOf("en", "fr")) {
                RuntimeEnvironment.setQualifiers("+$lang-$qualifier")
                compose.setContent {
                    IdeasTheme {
                        val density = LocalDensity.current
                        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) { content() }
                    }
                }
                if (suffix.isNotEmpty() && landscapeScrollTo != null) {
                    compose.onNode(androidx.compose.ui.test.hasScrollAction()).performScrollToIndex(landscapeScrollTo)
                }
                compose.onNode(isDialog()).captureRoboImage(File(dir, "$name$suffix-font1.3-$lang.png").path)
            }
        }
    }

    private val vfNoActions = dev.pfongkye.ideas.ui.VoiceFillActions()

    @Test
    fun vfDictationSheet() = vfDialog("vf-dictation-sheet") {
        DictationSheet(
            dev.pfongkye.ideas.pdf.voice.DictationState.Recording(7_000, 0.6f, 30_000), {}, {}, {},
        )
    }

    @Test
    fun vfRecording() = vfDialog("vf-recording") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Listening(emptyList()),
            dev.pfongkye.ideas.pdf.voice.DictationState.Recording(7_000, 0.6f, 30_000), vfNoActions,
        )
    }

    @Test
    fun vfProcessing() = vfDialog("vf-processing") {
        VoiceFillHost(dev.pfongkye.ideas.pdf.voice.VoiceFillState.Filling(1, 3), dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions)
    }

    private fun vfReview(): dev.pfongkye.ideas.pdf.voice.ReviewState {
        val name = FillTarget("p1t1", 0, TargetKind.TEXT, "Nom")
        val sex = FillTarget("p1t3", 0, TargetKind.CHECK_GROUP, "Demi-pension", options = listOf(TargetOption("Oui"), TargetOption("Non")))
        val city = FillTarget("p2t1", 1, TargetKind.TEXT, "Ville")
        return ReviewState.of(
            listOf(
                FillValidator.Fill(name, "Dupont", "je m'appelle Dupont", FillValidator.Status.OK),
                FillValidator.Fill(sex, "Oui", "elle mange à la cantine", FillValidator.Status.OK, 0),
                FillValidator.Fill(city, "Lyon", "on habite vers Lyon je crois", FillValidator.Status.NEEDS_CHECK),
            ),
        )
    }

    @Test
    fun vfReviewSheet() = vfDialog("vf-review") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Review(vfReview()), dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun vfModelNotInstalled() = vfDialog("vf-choose-model") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Choose(dev.pfongkye.ideas.pdf.voice.FillPrompt.NeedsChoice),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun vfScannedPdf() = vfDialog("vf-scanned") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.DictationOnly(dev.pfongkye.ideas.pdf.voice.DictationOnlyReason.SCANNED),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun vfResultSheet() = vfDialog("vf-result") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Done(
                dev.pfongkye.ideas.pdf.voice.ApplyReport(
                    applied = 4, ticksSkipped = listOf("Demi-pension"),
                    notPlaced = listOf(dev.pfongkye.ideas.pdf.voice.NotPlaced("Ville", "Lyon")), overlayItems = 3, tight = 1,
                ),
            ),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    /** The page after the fill: the values sit on the fixture page as items, ready to be moved. */
    private val vfPlaced = listOf(
        dev.pfongkye.ideas.pdf.TextItem("v1", 0, 124f, 153f, 14f, "Dupont"),
        dev.pfongkye.ideas.pdf.TextItem("v2", 0, 124f, 203f, 14f, "Marie"),
        dev.pfongkye.ideas.pdf.TextItem("v3", 0, 124f, 253f, 14f, "05/03/2026"),
        dev.pfongkye.ideas.pdf.MarkItem("v4", 0, 151f, 302f, 16f, dev.pfongkye.ideas.pdf.MarkKind.TICK),
    )

    @Test
    fun vfResultOnThePage() = shootScaled("vf-result-page-font1.3", 1.3f, height = 780) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = vfPlaced, fields = pdfFields, support = pdfUxFields, canUndo = true, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun vfResultOnThePageLandscape() = shootLandscape("vf-result-page-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, items = vfPlaced, fields = pdfFields, support = pdfUxFields, canUndo = true, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    /** The entry in landscape is the last button of the rail. */
    @Test
    fun vfEntryRail() = shootLandscape("vf-entry-rail-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, fields = pdfFields, support = pdfUxFields, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    private val backupActions = BackupActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
    private val keptFolder = FolderState(
        "content://com.google.android.apps.docs.storage/tree/folder", "com.google.android.apps.docs.storage", "Drive", FolderPermission.KEPT,
    )
    private val sampleBackups = listOf(
        BackupItem("ideas-backup-2026-05-02-0915.zip", 1_777_713_300_000, 48_300_000),
        BackupItem("ideas-backup-2026-04-25-2140.zip", 1_777_149_600_000, 45_100_000),
    )

    @Test
    fun backupNoFolder() = shootScaled("backup-no-folder", 1.3f, height = 900) {
        BackupScreen(BackupUiState(), backupActions)
    }

    @Test
    fun backupList() = shootScaled("backup-list", 1.3f, height = 1400) {
        BackupScreen(BackupUiState(folder = keptFolder, backups = sampleBackups, lastBackupAt = 1_777_713_300_000), backupActions)
    }

    @Test
    fun backupProgress() = shootScaled("backup-progress", 1.3f, height = 1400) {
        BackupScreen(
            BackupUiState(
                folder = keptFolder, backups = sampleBackups,
                job = JobStatus.Running(JobKind.BACKUP, JobPhase.WRITING, 120, 310, 21_000_000, 48_000_000),
            ),
            backupActions,
        )
    }

    @Test
    fun backupSuccess() = shootScaled("backup-success", 1.3f, height = 1400) {
        BackupScreen(
            BackupUiState(
                folder = keptFolder, backups = sampleBackups, lastBackupAt = 1_777_713_300_000,
                job = JobStatus.Finished("1", JobKind.BACKUP, JobOutcome.BackupDone("ideas-backup-2026-05-02-0915.zip", 48_300_000)),
            ),
            backupActions,
        )
    }

    @Test
    fun backupRestoreError() = shootScaled("backup-restore-error", 1.3f, height = 1400) {
        BackupScreen(
            BackupUiState(
                folder = keptFolder, backups = sampleBackups,
                job = JobStatus.Finished("2", JobKind.RESTORE, JobOutcome.Rejected(RejectReason.NEWER_SCHEMA)),
            ),
            backupActions,
        )
    }

    @Test
    fun backupReminder() = shootScaled("backup-reminder", 1.3f, height = 1400) {
        BackupScreen(
            BackupUiState(folder = keptFolder, backups = sampleBackups, lastBackupAt = 1_776_000_000_000, remind = true),
            backupActions,
        )
    }

    @Test
    fun providersKeys() = shootScaled("keys", 1.3f, height = 1450) {
        ProvidersScreen(ProvidersFixtures.keysOnly, ProvidersActions())
    }

    @Test
    fun providersSteps() = shootScaled("steps", 1.3f, height = 3000) {
        ProvidersScreen(ProvidersFixtures.base, ProvidersActions())
    }

    @Test
    fun providersPicker() = shootScaled("model-picker", 1.3f, height = 2350) {
        ProvidersScreen(ProvidersFixtures.base.copy(steps = ProvidersFixtures.base.steps.drop(1).take(1)), ProvidersActions(), pickersOpen = true)
    }

    @Test
    fun providersBrowser() = shootScaled("openrouter-browser", 1.3f, height = 1000) {
        ProvidersScreen(ProvidersFixtures.base.copy(browser = ProvidersFixtures.browser), ProvidersActions())
    }

    @Test
    fun providersUnavailable() = shootScaled("not-available", 1.3f, height = 1600) {
        ProvidersScreen(ProvidersFixtures.unavailable, ProvidersActions())
    }

    @Test
    fun providersKeyTestSuccess() = shootScaled("key-test-success", 1.3f, height = 1500) {
        ProvidersScreen(ProvidersFixtures.keyOk, ProvidersActions())
    }

    @Test
    fun providersKeyTestFailure() = shootScaled("key-test-failure", 1.3f, height = 1600) {
        ProvidersScreen(ProvidersFixtures.keyFailed, ProvidersActions())
    }

    @Test
    fun backupRestoreConfirm() {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        val manifest = BackupManifest(
            1, "1.0", 10, 3, 1_777_713_300_000, ManifestCounts(142, 380, 57),
            List(310) { ManifestFile("files/media/$it", 150_000, "00") },
        )
        val plan = RestorePlan(RestoreSource.InFolder("x.zip"), manifest, ManifestCounts(3, 5, 1), SchemaDecision.OLDER_MIGRATES)
        for (lang in listOf("en", "fr")) {
            RuntimeEnvironment.setQualifiers("+$lang-h900dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        Box(Modifier.width(360.dp)) {
                            BackupScreen(BackupUiState(folder = keptFolder, backups = sampleBackups, plan = plan), backupActions)
                        }
                    }
                }
            }
            compose.onNode(isDialog()).captureRoboImage(File(dir, "backup-restore-confirm-$lang.png").path)
        }
    }
    // ---- "Mes informations" (saved details). Invented names and values only. ----

    private val profileFields by lazy { dev.pfongkye.ideas.profile.StandardFields.load(RuntimeEnvironment.getApplication()) }
    private val profilePeople = dev.pfongkye.ideas.profile.Profile(
        listOf(
            dev.pfongkye.ideas.profile.Person(
                "me", dev.pfongkye.ideas.profile.PersonType.ME, "Camille",
                mapOf(
                    "last_name" to "Durand", "first_name" to "Camille", "birth_date" to "1986-04-12", "address" to "12 rue des Lilas",
                    "postal_code" to "69007", "city" to "Lyon", "phone" to "0612345678", "email" to "camille.durand@example.org",
                    "social_security" to "2 86 04 69 123 456 78", "profession" to "Infirmière",
                ),
            ),
            dev.pfongkye.ideas.profile.Person(
                "partner", dev.pfongkye.ideas.profile.PersonType.PARTNER, "Alex",
                mapOf("last_name" to "Martin", "first_name" to "Alex", "phone" to "0698765432", "address" to "12 rue des Lilas", "postal_code" to "69007", "city" to "Lyon"),
            ),
            dev.pfongkye.ideas.profile.Person(
                "child", dev.pfongkye.ideas.profile.PersonType.CHILD, "Léa",
                mapOf(
                    "last_name" to "Durand", "first_name" to "Léa", "birth_date" to "2016-05-03", "address" to "12 rue des Lilas",
                    "postal_code" to "69007", "city" to "Lyon", "school" to "École des Tilleuls", "class" to "CM1",
                ),
                listOf(dev.pfongkye.ideas.profile.CustomField("Numéro de badge cantine", "B-2041")),
            ),
        ),
    )
    private val profileReady = dev.pfongkye.ideas.profile.ProfileUi(dev.pfongkye.ideas.profile.ProfilePhase.READY, profilePeople)

    @Test
    fun profilePeopleList() = shootScaled("profile-people-font1.3", 1.3f, height = 860) {
        ProfileScreen(profileReady, profileFields, ProfileActions())
    }

    @Test
    fun profilePeopleListLandscape() = shootLandscape("profile-people-landscape-font1.3", 1.3f) {
        ProfileScreen(profileReady.copy(lockEnabled = true), profileFields, ProfileActions())
    }

    @Test
    fun profilePersonEditor() = shootScaled("profile-editor-font1.3", 1.3f, height = 1960) {
        ProfileScreen(profileReady.copy(openPersonId = "me"), profileFields, ProfileActions())
    }

    @Test
    fun profilePersonEditorWarnings() = shootScaled("profile-editor-warnings-font1.3", 1.3f, height = 1100) {
        val odd = profilePeople.person("me")!!.let { it.copy(fields = it.fields + ("postal_code" to "690") + ("phone" to "061234") + ("email" to "camille@") ) }
        ProfileScreen(profileReady.copy(profile = profilePeople.upsert(odd), openPersonId = "me"), profileFields, ProfileActions())
    }

    @Test
    fun profileLocked() = shootScaled("profile-locked-font1.3", 1.3f, height = 800) {
        ProfileScreen(dev.pfongkye.ideas.profile.ProfileUi(dev.pfongkye.ideas.profile.ProfilePhase.LOCKED, lockEnabled = true), profileFields, ProfileActions())
    }

    @Test fun profileDeleteAllConfirmEn() = profileDeleteAll("en")
    @Test fun profileDeleteAllConfirmFr() = profileDeleteAll("fr")
    private fun profileDeleteAll(lang: String) {
        assumeTrue(System.getProperty("screenshots") == "true")
        val dir = File(System.getProperty("screenshotDir")!!).apply { mkdirs() }
        run {
            RuntimeEnvironment.setQualifiers("+$lang-w360dp-h780dp")
            compose.setContent {
                IdeasTheme {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, 1.3f)) {
                        ProfileScreen(profileReady, profileFields, ProfileActions())
                    }
                }
            }
            val label = if (lang == "en") "Delete all my details" else "Supprimer toutes mes informations"
            compose.onNode(androidx.compose.ui.test.hasScrollAction()).performScrollToNode(androidx.compose.ui.test.hasText(label))
            compose.onNodeWithText(label).performClick()
            compose.onNode(isDialog()).captureRoboImage(File(dir, "profile-delete-all-confirm-font1.3-$lang.png").path)
        }
    }

    private val profileLines = listOf(
        dev.pfongkye.ideas.profile.PersonLine("child", "Léa", dev.pfongkye.ideas.profile.PersonType.CHILD),
        dev.pfongkye.ideas.profile.PersonLine("me", "Camille", dev.pfongkye.ideas.profile.PersonType.ME),
        dev.pfongkye.ideas.profile.PersonLine("partner", "Alex", dev.pfongkye.ideas.profile.PersonType.PARTNER),
        dev.pfongkye.ideas.profile.PersonLine("other", "Jeanne", dev.pfongkye.ideas.profile.PersonType.OTHER),
    )

    @Test
    fun profileWhoSeveral() = vfDialog("profile-who") {
        ProfileWhoDialog(profileLines, listOf("child", "me", "partner"), {}, {}, {})
    }

    private fun profileReview(): ReviewState {
        val src = { person: String, en: String, fr: String -> dev.pfongkye.ideas.pdf.voice.ProfileSource(person, if (java.util.Locale.getDefault().language == "fr") fr else en) }
        fun item(id: String, page: Int, label: String, value: String, source: dev.pfongkye.ideas.pdf.voice.ProfileSource, weak: Boolean = false) =
            dev.pfongkye.ideas.pdf.voice.ReviewItem(FillTarget(id, page, TargetKind.TEXT, label), value, null, "", weak, !weak, source)
        return ReviewState(
            listOf(
                item("p1t1", 0, "NOM de l'enfant", "Durand", src("Léa", "Last name", "Nom")),
                item("p1t2", 0, "Date de naissance", "03/05/2016", src("Léa", "Date of birth", "Date de naissance")),
                item("p1t3", 0, "Allergies", "NON", src("Léa", "Allergies", "Allergies"), weak = true),
                item("p1t4", 0, "Responsable 1 : Téléphone", "06 98 76 54 32", src("Alex", "Mobile phone", "Téléphone portable")),
                item("p1t5", 0, "Responsable 2 : Téléphone", "06 12 34 56 78", src("Camille", "Mobile phone", "Téléphone portable")),
                item("p1t6", 0, "Médecin traitant", "Dr Morel", src("Léa", "Family doctor", "Médecin traitant"), weak = true),
            ),
        )
    }

    @Test
    fun profileReviewSwapped() = vfDialog("profile-review-swapped") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Review(profileReview(), dev.pfongkye.ideas.pdf.voice.ProfileRun("Léa", listOf("Alex", "Camille"))),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun profileReviewCloudNotUsed() = vfDialog("profile-review-cloud-not-used") {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Review(profileReview(), dev.pfongkye.ideas.pdf.voice.ProfileRun("Léa", listOf("Camille", "Alex"), cloudStep = true)),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    /** A review where the saved details and the voice disagree on two fields: the saved values are selected, or the spoken one is chosen. */
    private fun profileConflictReview(spokenChosen: Boolean): ReviewState {
        val fr = java.util.Locale.getDefault().language == "fr"
        val saved = ReviewState.merge(
            listOf(
                dev.pfongkye.ideas.pdf.voice.ReviewItem(
                    FillTarget("p1t1", 0, TargetKind.TEXT, "Date de naissance"), "03/05/2016", null, "", false, true,
                    dev.pfongkye.ideas.pdf.voice.ProfileSource("Léa", if (fr) "Date de naissance" else "Date of birth"),
                ),
                dev.pfongkye.ideas.pdf.voice.ReviewItem(
                    FillTarget("p1t2", 0, TargetKind.TEXT, "Médecin traitant"), "Dr Morel", null, "", true, false,
                    dev.pfongkye.ideas.pdf.voice.ProfileSource("Léa", if (fr) "Médecin traitant" else "Family doctor"),
                ),
            ),
            listOf(
                dev.pfongkye.ideas.pdf.voice.ReviewItem(FillTarget("p1t1", 0, TargetKind.TEXT, "Date de naissance"), "13/05/2016", null, if (fr) "née le treize mai 2016" else "born on May 13th 2016", false, true),
                dev.pfongkye.ideas.pdf.voice.ReviewItem(FillTarget("p1t2", 0, TargetKind.TEXT, "Médecin traitant"), "Dr Moreau", null, "Dr Moreau", false, true),
            ),
        )
        return if (spokenChosen) saved.reduce(dev.pfongkye.ideas.pdf.voice.ReviewAction.Choose("p1t1", dev.pfongkye.ideas.pdf.voice.ReviewPick.SPOKEN)) else saved
    }

    @Test
    fun profileReviewConflictSavedSelected() = vfDialog("profile-review-conflict-saved", landscapeScrollTo = 2) {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Review(profileConflictReview(false), dev.pfongkye.ideas.pdf.voice.ProfileRun("Léa", listOf("Alex"))),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun profileReviewConflictSpokenChosen() = vfDialog("profile-review-conflict-spoken", landscapeScrollTo = 2) {
        VoiceFillHost(
            dev.pfongkye.ideas.pdf.voice.VoiceFillState.Review(profileConflictReview(true), dev.pfongkye.ideas.pdf.voice.ProfileRun("Léa", listOf("Alex"))),
            dev.pfongkye.ideas.pdf.voice.DictationState.Idle, vfNoActions,
        )
    }

    @Test
    fun profileFillEntryRailLandscape() = shootLandscape("profile-fill-entry-rail-landscape-font1.3", 1.3f) {
        PdfEditorContent(
            EditorUi(pdfUxTitle, pdfSizes, fields = pdfFields, support = pdfUxFields, showHint = false),
            EditorActions(render = pdfRender),
        )
    }

    @Test
    fun profilePdfHomeEntry() = shootScaled("profile-pdf-home-entry-font1.3", 1.3f, height = 800) {
        val thumb = picture("pdf-thumb", Color.rgb(235, 235, 235))
        PdfHomeScreen(PdfHomeState(pdfDocs, 4_200_000), thumbnail = { thumb })
    }
}
