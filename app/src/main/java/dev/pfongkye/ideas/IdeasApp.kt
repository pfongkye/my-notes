package dev.pfongkye.ideas

import android.app.Application
import androidx.room.Room
import dev.pfongkye.ideas.ai.AssetPromptLoader
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.KeystoreSecretStore
import dev.pfongkye.ideas.ai.SettingsProviderRegistry
import dev.pfongkye.ideas.ai.ondevice.AndroidDeviceProbe
import dev.pfongkye.ideas.ai.ondevice.LiteRtLmEngineFactory
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmark
import dev.pfongkye.ideas.ai.ondevice.ModelBenchmarkRunner
import dev.pfongkye.ideas.ai.ondevice.ModelCatalogue
import dev.pfongkye.ideas.ai.ondevice.ModelDownloadScheduler
import dev.pfongkye.ideas.ai.ondevice.ModelDownloader
import dev.pfongkye.ideas.ai.ondevice.ModelStore
import dev.pfongkye.ideas.ai.pipeline.ProcessingPipeline
import dev.pfongkye.ideas.ai.pipeline.ProcessingScheduler
import dev.pfongkye.ideas.ai.pipeline.RoomPipelineStore
import dev.pfongkye.ideas.data.CardRepository
import dev.pfongkye.ideas.data.CaptureRepository
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Hand-wired dependencies. A DI framework is not worth it at this size. */
class AppContainer(app: Application) {
    private val database: IdeasDatabase =
        Room.databaseBuilder(app, IdeasDatabase::class.java, "ideas.db").build()

    val settings = Settings(app)
    val secrets = KeystoreSecretStore(app)
    val scheduler = ProcessingScheduler(app)
    val captures = CaptureRepository(app, database.captureDao(), scheduler)
    val cards = CardRepository(database, database.cardDao())

    private val okHttpClient = OkHttpClient.Builder()
        .callTimeout(120, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()
    val gateway = CloudGateway(okHttpClient, settings, secrets)
    private val registry = SettingsProviderRegistry(settings, gateway, AssetPromptLoader(app))
    val pipeline = ProcessingPipeline(
        store = RoomPipelineStore(app.filesDir, database.captureDao(), database.cardDao()),
        providers = registry,
        speechLanguageTag = { settings.speechLanguageTag },
    )

    // On-device models (M6). Nothing here is used by the processing pipeline yet. Downloading a model
    // sends no user content, so it stays allowed while "Privacy: on-device only" is on.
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
    val modelBenchmarkRunner = ModelBenchmarkRunner(
        catalogue = modelCatalogue,
        store = modelStore,
        prefs = settings,
        benchmark = ModelBenchmark(LiteRtLmEngineFactory(), deviceProbe, app.cacheDir),
    )

    companion object {
        /** Name of the Hugging Face token in the [dev.pfongkye.ideas.ai.SecretStore]. */
        const val HF_TOKEN_NAME = "huggingface"
    }
}

class IdeasApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // No recording can be running when the process has just started.
        appScope.launch {
            container.captures.failInterruptedRecordings()
            container.captures.enqueuePending()
        }
    }
}
