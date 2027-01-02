package dev.pfongkye.ideas

import android.app.Application
import androidx.room.Room
import dev.pfongkye.ideas.ai.AssetPromptLoader
import dev.pfongkye.ideas.tasks.reconcileSafely
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.CloudRecommended
import dev.pfongkye.ideas.ai.KeyTester
import dev.pfongkye.ideas.ai.openrouter.OpenRouterModelList
import dev.pfongkye.ideas.ai.KeystoreSecretStore
import dev.pfongkye.ideas.ai.SettingsProviderRegistry
import dev.pfongkye.ideas.ai.ondevice.AndroidDeviceProbe
import dev.pfongkye.ideas.ai.ondevice.AndroidImagePreparer
import dev.pfongkye.ideas.ai.ondevice.BenchmarkResult
import dev.pfongkye.ideas.ai.ondevice.CatalogueModel
import dev.pfongkye.ideas.ai.ondevice.LiteRtLmEmbedderFactory
import dev.pfongkye.ideas.ai.ondevice.LiteRtLmEngineFactory
import dev.pfongkye.ideas.ai.ondevice.LiteRtLmOnDeviceEngineFactory
import dev.pfongkye.ideas.ai.ondevice.MediaCodecAudioDecoder
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmark
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmarkRunner
import dev.pfongkye.ideas.ai.ondevice.ModelCatalogue
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadScheduler
import dev.pfongkye.ideas.ai.ondevice.ModelDownloader
import dev.pfongkye.ideas.ai.ondevice.ModelMemoryProfile
import dev.pfongkye.ideas.ai.ondevice.ModelRuntime
import dev.pfongkye.ideas.ai.ondevice.ModelTask
import dev.pfongkye.ideas.ai.ondevice.ModelStore
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEmbeddingClient
import dev.pfongkye.ideas.ai.ondevice.OnDeviceEmbeddingPolicy
import dev.pfongkye.ideas.ai.ondevice.OnDeviceSpeechPolicy
import dev.pfongkye.ideas.ai.ondevice.OnDeviceFormFiller
import dev.pfongkye.ideas.ai.ondevice.OnDeviceImageReader
import dev.pfongkye.ideas.ai.ondevice.OnDeviceModelPolicy
import dev.pfongkye.ideas.ai.ondevice.OnDeviceRuntime
import dev.pfongkye.ideas.ai.ondevice.OnDeviceSpeechToText
import dev.pfongkye.ideas.ai.ondevice.OnDeviceStructurer
import dev.pfongkye.ideas.ai.ondevice.TestAudio
import dev.pfongkye.ideas.ai.ondevice.TestTranscriptionRunner
import dev.pfongkye.ideas.ai.ON_DEVICE_PROVIDER
import dev.pfongkye.ideas.backup.BackupPrefs
import dev.pfongkye.ideas.backup.ManifestCounts
import dev.pfongkye.ideas.backup.RestoreFinished
import dev.pfongkye.ideas.backup.RecoveryOutcome
import dev.pfongkye.ideas.backup.RecoveryStatus
import dev.pfongkye.ideas.backup.RestoreRecovery
import dev.pfongkye.ideas.data.MediaKind
import dev.pfongkye.ideas.ai.pipeline.ProcessingPipeline
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.pipeline.ProcessingProgress
import dev.pfongkye.ideas.ai.pipeline.ProcessingScheduler
import dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore
import dev.pfongkye.ideas.data.CardRepository
import dev.pfongkye.ideas.data.CaptureRepository
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.SearchRepository
import dev.pfongkye.ideas.data.Settings
import dev.pfongkye.ideas.capture.VoiceRecorder
import dev.pfongkye.ideas.pdf.PdfStore
import dev.pfongkye.ideas.pdf.voice.DictationRunner
import dev.pfongkye.ideas.pdf.voice.VoiceDictationRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Hand-wired dependencies. A DI framework is not worth it at this size. */
class AppContainer(app: Application) {
    /** What startup recovery found. The library screen shows a notice for a rollback or a failure, until dismissed. */
    val recoveryNotice = MutableStateFlow<RecoveryOutcome?>(null)

    init {
        // Before Room opens the database: put back the library of a restore that was cut short, then drop the
        // safety copy of the last restore (the app restarted, so the restored library is the one in use).
        // Nothing here may throw: a failure must never stop the app from starting.
        try {
            val workDir = File(app.noBackupFilesDir, "backup-work")
            val outcome = RestoreRecovery.recoverSafely(workDir)
            if (outcome.status == RecoveryStatus.ROLLED_BACK || outcome.status == RecoveryStatus.FAILED_KEPT_SAFETY_COPY) {
                recoveryNotice.value = outcome
            }
            if (outcome.status != RecoveryStatus.FAILED_KEPT_SAFETY_COPY) {
                Thread({
                    try {
                        RestoreRecovery.deleteSafetyCopies(workDir)
                    } catch (e: Throwable) {
                        android.util.Log.w(RestoreRecovery.LOG_TAG, "safety cleanup failed: ${e.javaClass.simpleName}")
                    }
                }, "backup-safety-cleanup").start()
            }
        } catch (e: Throwable) {
            android.util.Log.w(RestoreRecovery.LOG_TAG, "startup recovery failed: ${e.javaClass.simpleName}")
        }
    }

    private val database: IdeasDatabase =
        Room.databaseBuilder(app, IdeasDatabase::class.java, "ideas.db")
            .addMigrations(*IdeasDatabase.MIGRATIONS)
            .addCallback(dev.pfongkye.ideas.sync.SyncTriggers.callback)
            .build()

    /** The household key and this phone's sync identity. Lazy because the secret store is declared further down. */
    val householdStore: dev.pfongkye.ideas.sync.HouseholdStore by lazy {
        dev.pfongkye.ideas.sync.SecretHouseholdStore(secrets, defaultName = { android.os.Build.MODEL })
    }

    /** The household sync: state machine of the household screen. Lazy, it needs the secret store. */
    val household: dev.pfongkye.ideas.sync.HouseholdController by lazy {
        dev.pfongkye.ideas.sync.HouseholdController(
            store = householdStore,
            data = dev.pfongkye.ideas.sync.RoomHouseholdData(syncLog, database.syncDao()),
            sessions = dev.pfongkye.ideas.sync.DatabaseSyncSessionRunner(database, expenses, syncLog, syncRestoreFlag),
            transports = dev.pfongkye.ideas.sync.nearby.NearbySyncTransportFactory(app),
            permissions = { dev.pfongkye.ideas.sync.HouseholdPermissions.missing(app) },
            playServices = dev.pfongkye.ideas.sync.nearby.GmsPlayServicesCheck(app),
            // Budget alerts raised by expenses received from the household are posted like those of a local save.
            alerts = { events ->
                val notifier = dev.pfongkye.ideas.expenses.ExpenseNotifier(app)
                val categories = database.expenseDao().categories()
                events.forEach { event ->
                    val name = event.budget.categoryId?.let { id ->
                        categories.firstOrNull { it.id == id }?.let { dev.pfongkye.ideas.expenses.categoryLabel(app.resources, it) }
                    }
                    notifier.notify(event, name, expenses.currency())
                }
            },
        )
    }

    /** The held expenses that look like local ones, and the two ways to settle each. */
    val duplicateReview: dev.pfongkye.ideas.sync.DuplicateReview by lazy {
        dev.pfongkye.ideas.sync.DuplicateReview(database, expenses) { System.currentTimeMillis() }
    }

    /** Set by a restore; the next sync then starts a new epoch (see `SyncRestoreFlag`). */
    val syncRestoreFlag: dev.pfongkye.ideas.sync.SyncRestoreFlag = dev.pfongkye.ideas.sync.PrefsSyncRestoreFlag(app)

    val receipts = dev.pfongkye.ideas.expenses.ReceiptStore(File(app.filesDir, "expenses/receipts"))

    val syncLog = dev.pfongkye.ideas.sync.SyncLog(database, database.syncDao(), database.expenseDao())

    val expenses = dev.pfongkye.ideas.expenses.ExpenseRepository(
        database.expenseDao(),
        receipts,
        syncLog,
    ) { settings.expenseCurrency ?: dev.pfongkye.ideas.expenses.ExpenseRepository.defaultCurrency() }

    val receiptAnalysis = dev.pfongkye.ideas.expenses.ReceiptAnalysisScheduler(app, expenses)

    /** The share target imports receipts through this. */
    val receiptImporter = dev.pfongkye.ideas.expenses.imports.ReceiptImporter(expenses, receipts, receiptAnalysis::enqueue)

    // Bank sync. Lazy because the secret store and the HTTP client are declared further down. The session id is in the
    // secret store (never in Room, never in a backup), the key pair is in the AndroidKeyStore.
    val bankKeys = dev.pfongkye.ideas.expenses.bank.KeystoreJwtSigner()
    val bankConnection: dev.pfongkye.ideas.expenses.bank.BankConnectionStore by lazy { dev.pfongkye.ideas.expenses.bank.SecretBankConnectionStore(secrets) }
    val bankSettings: dev.pfongkye.ideas.expenses.bank.BankSyncSettings by lazy { dev.pfongkye.ideas.expenses.bank.PrefsBankSyncSettings(app) }
    /** Proposals to link read receipts to bank movements. Refreshed after a receipt is read and after a bank sync. */
    val receiptLinks by lazy {
        dev.pfongkye.ideas.expenses.links.ReceiptLinkController(
            dev.pfongkye.ideas.expenses.links.ReceiptLinkProposals(expenses, database.bankDao()),
            dev.pfongkye.ideas.expenses.links.ReceiptLinker(expenses, database.bankDao(), database),
        )
    }
    val bank by lazy { dev.pfongkye.ideas.expenses.bank.BankRepository(database.bankDao(), expenses, database) }
    val bankSync by lazy {
        dev.pfongkye.ideas.expenses.bank.BankSyncController(
            store = bankConnection,
            keys = bankKeys,
            settings = bankSettings,
            schedule = dev.pfongkye.ideas.expenses.bank.WorkManagerBankSyncSchedule(app),
            dao = database.bankDao(),
            afterSync = { receiptLinks.refresh() },
        ) { applicationId -> dev.pfongkye.ideas.expenses.bank.OkHttpEnableBankingClient(okHttpClient, applicationId, bankKeys) }
    }

    /** The background sync of the periodic work. [notifier] tells the user about new drafts or an ended consent. */
    fun bankSyncRunner(notifier: dev.pfongkye.ideas.expenses.bank.BankSyncNotifier) = dev.pfongkye.ideas.expenses.bank.BankSyncRunner(bankConnection, bankSettings, notifier) {
        dev.pfongkye.ideas.expenses.bank.BankSyncService(
            dev.pfongkye.ideas.expenses.bank.OkHttpEnableBankingClient(okHttpClient, bankConnection.load().applicationId, bankKeys),
            bankConnection,
            database.bankDao(),
            afterSync = { receiptLinks.refresh() },
        ).sync()
    }

    /** Closes Room for a restore. The process restarts afterwards, so the container is never used again. */
    fun closeDatabase() = database.close()

    /** Rows of the live library, for the backup screen and the restore confirmation. Blocking. */
    fun libraryCounts(): ManifestCounts = ManifestCounts(
        captures = countRows("capture"),
        cards = countRows("card"),
        media = countRows("media"),
    )

    private fun countRows(table: String): Int =
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { if (it.moveToFirst()) it.getInt(0) else 0 }

    /** Set by a finished restore that closed the database. The main screen then asks for a restart. */
    val restoreFinished = MutableStateFlow<RestoreFinished?>(null)

    val backupPrefs = BackupPrefs(app)

    val settings = Settings(app)
    val secrets = KeystoreSecretStore(app)
    val scheduler = ProcessingScheduler(app, settings) { id -> database.captureDao().listMedia(id).map { it.kind } }
    val captures = CaptureRepository(app, database.captureDao(), scheduler)
    /** The card DAO, for the reminder worker that runs outside any screen. */
    val cardDao get() = database.cardDao()

    val reminders = dev.pfongkye.ideas.tasks.WorkManagerReminderScheduler(app, database.cardDao())
    val cards = CardRepository(database, database.cardDao(), queue = scheduler, modelId = { embeddingModelId() }, reminders = reminders)
    val search = SearchRepository(database, database.searchDao(), app.filesDir)

    /**
     * Saved personal details for forms. Encrypted, in `noBackupFilesDir/profile`, a sibling of the PDF folder:
     * outside Room, never in a backup and never sent to a cloud provider.
     */
    val profileStore = dev.pfongkye.ideas.profile.ProfileStore(
        File(app.noBackupFilesDir, dev.pfongkye.ideas.profile.ProfileStore.FOLDER),
        dev.pfongkye.ideas.profile.KeystoreProfileCrypto(),
    )

    /** The optional lock of the saved details (device code or biometrics), and the catalogue of standard fields. */
    val profileLock = dev.pfongkye.ideas.profile.ProfileLockGate(dev.pfongkye.ideas.profile.PrefsProfileLockSetting(app))
    val standardFields by lazy { dev.pfongkye.ideas.profile.StandardFields.load(app) }

    /** PDFs of the forms module. In the no-backup folder like the models: they are never uploaded. */
    val pdfStore = PdfStore(File(app.noBackupFilesDir, "pdf"))

    /**
     * Saved signatures. A sibling of the PDF folder, not inside it: the backup copies `noBackupFilesDir/pdf/` only,
     * and signatures must stay on this phone (docs/decisions.md).
     */
    val signatureStore = dev.pfongkye.ideas.pdf.SignatureStore(File(app.noBackupFilesDir, dev.pfongkye.ideas.pdf.SignatureStore.FOLDER))

    /** Id of a PDF the share receiver just stored. The main screen opens it and clears this. */
    val pdfToOpen = MutableStateFlow<String?>(null)

    /** The Learn module (own database, own keys). Opened on first use, so the module off costs nothing. */
    val learn: dev.pfongkye.ideas.learn.LearnComponents by lazy {
        dev.pfongkye.ideas.learn.LearnComponents.open(app, secrets) { settings.onDeviceOnly }
    }

    /** Clients the Learn ingestion uses when a step runs on the device, and the prompt files. */
    val learnPrompts: dev.pfongkye.ideas.ai.PromptLoader get() = prompts
    val learnOnDeviceAnswerer: dev.pfongkye.ideas.ai.Answerer get() = onDeviceAnswerer
    val learnOnDeviceReader: dev.pfongkye.ideas.ai.ImageReader get() = onDeviceImageReader

    /** Files or text another app shared to Learn. The Learn tab reads it once and clears it. */
    val learnShare = MutableStateFlow<dev.pfongkye.ideas.learn.ingest.LearnShare?>(null)

    private val okHttpClient = OkHttpClient.Builder()
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
    val gateway = CloudGateway(okHttpClient, settings, secrets)
    val keyTester = KeyTester(gateway)
    val openRouterModels = OpenRouterModelList(gateway, File(app.noBackupFilesDir, "openrouter"))

    /** The short list of recommended cloud models. An unreadable file means no recommendations, never a crash. */
    val cloudRecommended: CloudRecommended = try {
        CloudRecommended.parse(app.assets.open(CloudRecommended.ASSET_PATH).bufferedReader().use { it.readText() })
    } catch (_: Exception) {
        CloudRecommended(emptyList())
    }

    // On-device models (M6). Downloading a model sends no user content, so it stays allowed while
    // "Privacy: on-device only" is on.
    val deviceProbe = AndroidDeviceProbe(app)
    val modelCatalogue: ModelCatalogue =
        ModelCatalogue.parse(app.assets.open(ModelCatalogue.ASSET_PATH).bufferedReader().use { it.readText() })
    val modelStore = ModelStore(File(app.noBackupFilesDir, "models"))
    val modelDownloader = ModelDownloader(
        client = okHttpClient,
        store = modelStore,
        freeSpace = deviceProbe::freeStorageBytes,
        token = { secrets.getNamed(HF_TOKEN_NAME) },
    )
    val modelDownloads = ModelDownloadScheduler(app, settings)
    val onDeviceRuntime = OnDeviceRuntime(
        factory = LiteRtLmOnDeviceEngineFactory(),
        cacheDir = app.cacheDir,
        probe = deviceProbe,
        installedModels = {
            modelCatalogue.models.filter { it.runtime == ModelRuntime.LITERT_LM && modelStore.isInstalled(it) }.map { model ->
                val file = modelStore.installedFile(model)
                ModelMemoryProfile(
                    path = file.path,
                    name = model.displayName,
                    fileBytes = file.length(),
                    minRamGb = model.minRamGb,
                    benchmark = BenchmarkResult.fromJson(settings.lastBenchmarkJson(model.id)),
                    readsImages = model.task == ModelTask.TEXT_IMAGE,
                )
            }
        },
        loadMarker = settings,
    )
    val modelBenchmarkRunner = ModelBenchmarkRunner(
        catalogue = modelCatalogue,
        store = modelStore,
        prefs = settings,
        benchmark = ModelBenchmark(LiteRtLmEngineFactory(), deviceProbe, app.cacheDir),
        speech = onDeviceRuntime,
    )

    private val prompts = AssetPromptLoader(app)
    private val onDeviceSpeech = OnDeviceSpeechToText(modelCatalogue, modelStore, onDeviceRuntime, MediaCodecAudioDecoder(), prompts)

    /** The "Test transcription" section of the AI models screen. Reads captures, never changes them. */
    val testTranscription = TestTranscriptionRunner(
        loadAudio = { captureId ->
            captures.listMedia(captureId).firstOrNull { it.kind == MediaKind.AUDIO }?.let { media ->
                // An on-device transcript from the queue is not a cloud reference, so only other providers count.
                val cloud = cards.transcript(captureId)?.takeIf { it.provider != ON_DEVICE_PROVIDER }?.text
                TestAudio(captures.mediaFile(media), cloud)
            }
        },
        transcribe = { file, lang, modelId, progress ->
            onDeviceSpeech.transcribeMeasured(file, lang, exclusive = true, modelId = modelId, onProgress = progress)
        },
        benchmarkRunning = { modelBenchmarkRunner.running.value != null },
        languageTag = { settings.speechLanguageTag },
    )
    private val onDeviceStructurer = OnDeviceStructurer(modelCatalogue, modelStore, onDeviceRuntime, prompts, diagnostics = { android.util.Log.w("IdeasStructure", it) })
    private val onDeviceFormFiller = OnDeviceFormFiller(modelCatalogue, modelStore, onDeviceRuntime, prompts, diagnostics = { android.util.Log.w("IdeasFormFill", it) })
    private val onDeviceImageReader = OnDeviceImageReader(
        modelCatalogue, modelStore, onDeviceRuntime, prompts,
        chosenModelId = { settings.onDeviceImageModelId },
        preparer = AndroidImagePreparer(),
        maxPdfPages = { settings.pdfPagesOnDevice },
        diagnostics = { android.util.Log.i("OnDeviceImageReader", it) },
    )
    private val onDeviceEmbeddingClient = OnDeviceEmbeddingClient(
        modelCatalogue, modelStore, LiteRtLmEmbedderFactory(), File(app.cacheDir, "embedding"),
        // The same lock as the other on-device steps, and the embedding model is freed before a language model loads.
        modelLock = object : dev.pfongkye.ideas.ai.ondevice.ModelLock {
            override suspend fun <T> run(block: suspend () -> T): T = onDeviceRuntime.withExclusive(block)
        },
    ).also { client -> onDeviceRuntime.addBeforeLoadHook(client::release) }
    private val onDeviceAnswerer = dev.pfongkye.ideas.ai.ondevice.OnDeviceAnswerer(modelCatalogue, modelStore, onDeviceRuntime)
    private val registry = SettingsProviderRegistry(
        config = settings,
        gateway = gateway,
        prompts = prompts,
        onDeviceSpeechToText = onDeviceSpeech,
        onDeviceStructurer = onDeviceStructurer,
        onDeviceImageReader = onDeviceImageReader,
        audioDecoder = MediaCodecAudioDecoder(),
        onDeviceFormFiller = onDeviceFormFiller,
        onDeviceEmbeddingClient = onDeviceEmbeddingClient,
        onDeviceAnswerer = onDeviceAnswerer,
    )
    private val cacheRoot = app.cacheDir

    /**
     * A dictation for the PDF editor: records with the microphone and transcribes with the speech step as set in
     * Settings, through the same registry as the capture pipeline (so N4 holds). The temporary audio goes to the cache
     * folder [folder], which no backup reads. Each runner has its own folder, as each sweeps its files when it starts.
     */
    fun newDictationRunner(scope: kotlinx.coroutines.CoroutineScope, recorder: VoiceRecorder, folder: String = "dictation"): DictationRunner = DictationRunner(
        recorder = VoiceDictationRecorder(recorder),
        speech = registry::speechToText,
        tempDir = File(cacheRoot, folder),
        language = { settings.speechLanguageTag },
        scope = scope,
    )

    val progress = ProcessingProgress()
    val pipeline = ProcessingPipeline(
        store = RoomPipelineStore(app.filesDir, database.captureDao(), database.cardDao()),
        providers = registry,
        speechLanguageTag = { settings.speechLanguageTag },
        progress = progress,
        runsOnDevice = { settings.mode(it) == ProcessingMode.ON_DEVICE },
    )

    /**
     * Voice filling of forms as the settings say, through the same registry as the other steps (so N4 holds). The PDF editor
     * asks [formFillingReadiness] first and only then calls this.
     */
    fun formFiller() = registry.formFiller()

    /** The image reader as the settings say, through the same registry as the capture pipeline (so N4 holds). Used for expense receipts. */
    fun imageReader() = registry.imageReader()

    /** Whether voice filling can start, and if not what the user must choose. Nothing is sent to find out. */
    fun formFillingReadiness(): dev.pfongkye.ideas.ai.FormFillingReadiness = dev.pfongkye.ideas.ai.FormFillingPolicy.readiness(
        config = settings,
        chosen = settings.hasChosenMode(dev.pfongkye.ideas.ai.Capability.FORM_FILLING),
        onDeviceInstalled = onDeviceModelReady(),
        hasKey = { secrets.has(it) },
    )

    /**
     * Embeddings as the settings say, through the same registry as the other steps (so N4 holds). A caller asks
     * [embeddingReadiness] first and starts only on READY: nothing runs before the user confirmed.
     */
    fun embeddingClient() = registry.embeddingClient()

    /** Why embedding cannot start now, or READY. Nothing is sent to find out. */
    fun embeddingReadiness(): dev.pfongkye.ideas.ai.EmbeddingReadiness = dev.pfongkye.ideas.ai.EmbeddingConsent.readiness(
        config = settings,
        confirmedSignature = settings.embeddingConsent,
        onDeviceInstalled = onDeviceEmbeddingReady(),
        hasKey = { secrets.has(it) },
    )

    /**
     * Names the model that makes the vectors now: `device|<catalogue id>` or `provider|<model>`. Vectors carry it, and
     * vectors of another name are ignored by search until the card is embedded again. Null when the device has no model.
     */
    fun embeddingModelId(): String? {
        if (settings.mode(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS) == dev.pfongkye.ideas.ai.ProcessingMode.ON_DEVICE) {
            return OnDeviceEmbeddingPolicy.pickModel(modelCatalogue, modelStore::isInstalled)?.let { "device|${it.id}" }
        }
        val provider = settings.provider(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS)
        return "${provider.name.lowercase()}|${settings.model(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS, provider)}"
    }

    /** True when the query is embedded by a provider (a longer pause before it is sent). */
    fun embeddingIsCloud(): Boolean = settings.mode(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS) == dev.pfongkye.ideas.ai.ProcessingMode.CLOUD

    /**
     * True when expense text may be embedded: on device always, with a cloud provider only after the user allowed
     * expense data for that provider and model (a changed provider or model asks again).
     */
    fun expenseSearchAllowed(): Boolean =
        dev.pfongkye.ideas.expenses.search.ExpenseSearchConsent.allowed(settings, settings.expenseSearchConsent)

    /** Records that the user allowed expense text for the selected cloud provider and model, then queues the indexing. */
    suspend fun allowExpenseSearch() {
        settings.expenseSearchConsent = dev.pfongkye.ideas.ai.EmbeddingConsent.signature(settings)
        requestEmbeddings(onlyIfMissing = false)
    }

    /** Takes the expense consent back. Vectors already made stay on the phone, nothing new is sent. */
    fun revokeExpenseSearch() {
        settings.expenseSearchConsent = null
    }

    /** Hybrid search over expenses, receipt products and bank drafts. Embeds the query only when [expenseSearchAllowed]. */
    val expenseSearch = dev.pfongkye.ideas.expenses.search.ExpenseSearch(
        database = database,
        readiness = ::embeddingReadiness,
        modelId = ::embeddingModelId,
        client = ::embeddingClient,
        cloudAllowed = ::expenseSearchAllowed,
        isCloud = ::embeddingIsCloud,
    )

    /** Search by meaning on top of [search]. Does nothing unless [embeddingReadiness] is READY. */
    val semanticSearch = dev.pfongkye.ideas.data.SemanticSearch(
        search = search,
        embeddings = database.embeddingDao(),
        readiness = ::embeddingReadiness,
        modelId = ::embeddingModelId,
        client = ::embeddingClient,
    )

    /** Whether Ask my ideas can run now, in the cloud or on the device. Nothing is sent by asking. */
    fun askPlan(): dev.pfongkye.ideas.ai.AskPlan = dev.pfongkye.ideas.ai.AskPlan.of(
        config = settings,
        chosen = settings.hasChosenMode(dev.pfongkye.ideas.ai.Capability.ANSWERING),
        confirmed = settings.answeringConsent,
        onDeviceInstalled = onDeviceModelReady(),
        hasKey = secrets::has,
    )

    fun answerer() = registry.answerer()

    /**
     * The text model that reads the products of an expense receipt, or null. It is the "Answering" step of the providers
     * settings, so its provider, "on-device only" and the missing key work as for any step and never fall back to the cloud.
     * It is used only after the user chose a mode for that step; without a choice nothing leaves the device and the
     * offline parser keeps the lines.
     */
    fun receiptLineExtractor(): dev.pfongkye.ideas.expenses.ReceiptAiExtractor? {
        if (!settings.hasChosenMode(dev.pfongkye.ideas.ai.Capability.ANSWERING)) return null
        val answerer = registry.answerer()
        return dev.pfongkye.ideas.expenses.ReceiptAiExtractor(
            model = { system, user -> answerer.answer(system, user) },
            system = prompts.load(dev.pfongkye.ideas.ai.PromptNames.RECEIPT_LINES).text,
        )
    }

    val answerPrompt: String get() = prompts.load(dev.pfongkye.ideas.ai.PromptNames.ANSWER).text

    val answerRetriever = dev.pfongkye.ideas.data.AnswerRetriever(
        // Ask answers from the whole library: archived and completed cards are still sources.
        keyword = { word -> search.search(word, dev.pfongkye.ideas.data.SearchFilters.WHOLE_LIBRARY) },
        semantic = { question, keyword -> semanticSearch.fuse(question, dev.pfongkye.ideas.data.SearchFilters.WHOLE_LIBRARY, keyword) },
        load = { id -> database.cardDao().getCard(id)?.let(dev.pfongkye.ideas.data.AnswerRetriever::sourceOf) },
    )

    private val embeddingScheduler = dev.pfongkye.ideas.embedding.EmbeddingScheduler(app)

    /** The background embedding of the library. Starts nothing before [embeddingReadiness] is READY. */
    val embeddingJob = dev.pfongkye.ideas.embedding.EmbeddingJob(
        runner = dev.pfongkye.ideas.expenses.search.ExpenseSearchConsent.jobPass(database, settings) { settings.expenseSearchConsent },
        readiness = ::embeddingReadiness,
        modelId = ::embeddingModelId,
        client = ::embeddingClient,
        isPaused = { settings.embeddingPaused },
        memoryOk = {
            settings.mode(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS) != dev.pfongkye.ideas.ai.ProcessingMode.ON_DEVICE || !deviceProbe.lowMemory
        },
    )

    /** Drops every expense vector and queues a new run (the "Rebuild meaning index" action). */
    suspend fun reindexExpenses() {
        dev.pfongkye.ideas.expenses.search.ExpenseEmbeddingRunner(database).reindexAll()
        requestEmbeddings(onlyIfMissing = false)
    }

    /** Emits when an expense, a receipt line, a category, a product or a bank draft changed: the expense index may be stale. */
    fun expenseChanges(): kotlinx.coroutines.flow.Flow<Set<String>> =
        database.invalidationTracker.createFlow("expense", "receipt_line", "expense_category", "product", "bank_transaction")

    /** Frees the on-device embedding model. */
    fun releaseEmbeddingModel() = onDeviceEmbeddingClient.release()

    /**
     * Queues the embedding run when the user confirmed the step, did not pause it, and [onlyIfMissing] is false or some
     * card has no vector of the current model (the start check: one count, nothing is read or sent). Returns without
     * waiting for the run.
     */
    suspend fun requestEmbeddings(onlyIfMissing: Boolean) {
        if (settings.embeddingPaused || embeddingReadiness() != dev.pfongkye.ideas.ai.EmbeddingReadiness.READY) return
        val model = embeddingModelId() ?: return
        if (onlyIfMissing && database.embeddingDao().countMissing(model) == 0 &&
            (!expenseSearchAllowed() || dev.pfongkye.ideas.expenses.search.ExpenseEmbeddingRunner(database).countMissing(model) == 0)
        ) {
            return
        }
        embeddingScheduler.enqueue(needsNetwork = settings.mode(dev.pfongkye.ideas.ai.Capability.EMBEDDINGS) != dev.pfongkye.ideas.ai.ProcessingMode.ON_DEVICE)
    }

    /** Pauses the embedding: the run stops and nothing is queued until [resumeEmbeddings]. Vectors made so far stay. */
    suspend fun pauseEmbeddings() {
        settings.embeddingPaused = true
        embeddingScheduler.cancel()
    }

    suspend fun resumeEmbeddings() {
        settings.embeddingPaused = false
        requestEmbeddings(onlyIfMissing = false)
    }

    /** Stops the current run without pausing: the next start check or edit queues a run again. */
    suspend fun cancelEmbeddings() = embeddingScheduler.cancel()

    fun embeddingProgress() = embeddingScheduler.progress()

    /** True when an embedding model is installed, so on-device embeddings can run. */
    fun onDeviceEmbeddingReady(): Boolean = OnDeviceEmbeddingPolicy.pickModel(modelCatalogue, modelStore::isInstalled) != null

    /** True when a model that can transcribe is installed, so on-device speech-to-text can run. */
    fun onDeviceSpeechReady(): Boolean = OnDeviceSpeechPolicy.pickModel(modelCatalogue, modelStore::isInstalled) != null

    /** True when a model that can structure text and read images is installed. */
    fun onDeviceModelReady(): Boolean = OnDeviceModelPolicy.pickModel(modelCatalogue, modelStore::isInstalled) != null

    /** The installed models the user can pick for on-device image reading. */
    fun onDeviceImageModels(): List<CatalogueModel> = OnDeviceModelPolicy.imageModels(modelCatalogue, modelStore::isInstalled)

    companion object {
        /** Name of the Hugging Face token in the [dev.pfongkye.ideas.ai.SecretStore]. */
        const val HF_TOKEN_NAME = "huggingface"
    }
}

class IdeasApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private companion object {
        const val EMBEDDING_DEBOUNCE_MS = 5_000L
    }

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // No recording can be running when the process has just started.
        appScope.launch {
            container.modelStore.removeLegacyModels()
            container.captures.failInterruptedRecordings()
            container.captures.enqueuePending()
        }
        // A receipt reading that was running when the process died (or came back with a restore) is queued again.
        appScope.launch {
            try {
                container.receiptAnalysis.resumeRunning()
            } catch (e: Exception) {
                android.util.Log.w("ReceiptAnalysis", "resume failed: ${e.javaClass.simpleName}")
            }
        }
        // Reminders: plan again every open dated task of a Kept card. Covers a restore and a force stop (which cancels
        // WorkManager's work until the next launch). A time zone or clock change is handled by ClockChangeReceiver.
        // WorkManager restores its own work after a reboot.
        appScope.launch {
            container.reminders.reconcileSafely { android.util.Log.w("Reminders", "reconcile failed: $it") }
        }
        // After a restore, or any other way the index and the cards could differ, rebuild the search index.
        appScope.launch {
            try {
                container.search.ensureConsistentIndex()
            } catch (e: Exception) {
                android.util.Log.w("SearchIndex", "index check failed: ${e.javaClass.simpleName}")
            }
        }
        // Vectors: queue the missing ones at start (no wait, no model call here), and again a few seconds after the
        // cards change (an edit, a merge, a "Relire"). Nothing runs before the user confirmed the step.
        appScope.launch {
            try {
                container.requestEmbeddings(onlyIfMissing = true)
            } catch (e: Exception) {
                android.util.Log.w("Embeddings", "start check failed: ${e.javaClass.simpleName}")
            }
        }
        // Expenses, receipt lines, categories, products and bank drafts feed their own index, queued the same way.
        appScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            container.expenseChanges().drop(1).debounce(EMBEDDING_DEBOUNCE_MS).collect {
                try {
                    container.requestEmbeddings(onlyIfMissing = false)
                } catch (e: Exception) {
                    android.util.Log.w("Embeddings", "expense queue failed: ${e.javaClass.simpleName}")
                }
            }
        }
        appScope.launch {
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            container.search.observeChanges().drop(1).debounce(EMBEDDING_DEBOUNCE_MS).collect {
                try {
                    container.requestEmbeddings(onlyIfMissing = false)
                } catch (e: Exception) {
                    android.util.Log.w("Embeddings", "queue failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}
