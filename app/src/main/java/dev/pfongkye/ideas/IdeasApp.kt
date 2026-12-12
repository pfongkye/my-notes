package dev.pfongkye.ideas

import android.app.Application
import androidx.room.Room
import dev.pfongkye.ideas.data.CaptureRepository
import dev.pfongkye.ideas.data.IdeasDatabase
import dev.pfongkye.ideas.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hand-wired dependencies. A DI framework is not worth it at this size. */
class AppContainer(app: Application) {
    private val database: IdeasDatabase =
        Room.databaseBuilder(app, IdeasDatabase::class.java, "ideas.db").build()

    val captures = CaptureRepository(app, database.captureDao())
    val settings = Settings(app)
}

class IdeasApp : Application() {
    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // No recording can be running when the process has just started.
        appScope.launch { container.captures.failInterruptedRecordings() }
    }
}
