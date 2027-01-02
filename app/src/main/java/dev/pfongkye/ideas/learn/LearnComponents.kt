package dev.pfongkye.ideas.learn

import android.content.Context
import androidx.room.Room
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SecretStore
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.profile.AlwaysAllowParentGate
import dev.pfongkye.ideas.learn.profile.LearnProfiles
import dev.pfongkye.ideas.learn.profile.ParentGate
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnDefaultsEditor
import dev.pfongkye.ideas.learn.settings.LearnModelAccess
import dev.pfongkye.ideas.learn.settings.LearnSecrets
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import dev.pfongkye.ideas.learn.study.ReviewService
import dev.pfongkye.ideas.learn.study.StudyRepository
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The hand-wired parts of the Learn module, created on first use so an app with the module off never opens
 * `learn.db`. [notesSecrets] is read only by [copyKeysFromNotes]. [readGlobalOnDeviceOnly] reads the global switch and
 * nothing here writes it.
 */
class LearnComponents(
    val db: LearnDatabase,
    private val notesSecrets: SecretStore,
    private val readGlobalOnDeviceOnly: () -> Boolean,
    modelCacheDir: File,
    val parentGate: ParentGate = AlwaysAllowParentGate,
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(),
) {
    val settings = LearnSettingsStore(db.dao())
    val profiles = LearnProfiles(db, settings)
    val study = StudyRepository(db)
    val reviews = ReviewService(db, settings, study)
    val secrets = LearnSecrets(notesSecrets)
    val defaultsEditor = LearnDefaultsEditor(settings, parentGate)
    val gate = LearnAiGate(settings, readGlobalOnDeviceOnly, hasKey = { secrets.has(it) })

    fun globalOnDeviceOnly(): Boolean = readGlobalOnDeviceOnly()

    fun copyKeysFromNotes(): Int = secrets.copyFrom(notesSecrets)

    /**
     * The public model list and the key test, decided by the module privacy value of the profile and kept in a Learn-only
     * cache. Nothing here reads the model cache of Notes.
     */
    val models = LearnModelAccess(gate, client, secrets, modelCacheDir)

    /** Checks the Learn key of [provider]. Blocked (nothing sent) when Learn may not use the cloud for [profileId]. */
    suspend fun testKey(profileId: String, provider: Provider): KeyTestResult = models.testKey(profileId, provider)

    /** Deletes every Learn row (R22.2). Other databases and the Learn keys stay. */
    suspend fun deleteAllData() = profiles.deleteAll()

    companion object {
        fun open(context: Context, notesSecrets: SecretStore, globalOnDeviceOnly: () -> Boolean): LearnComponents {
            val db = Room.databaseBuilder(context.applicationContext, LearnDatabase::class.java, LearnDatabase.FILE_NAME)
                .addMigrations(*LearnDatabase.MIGRATIONS)
                .build()
            // noBackupFilesDir: the model list cache of Learn is app-private and not backed up.
            return LearnComponents(db, notesSecrets, globalOnDeviceOnly, File(context.applicationContext.noBackupFilesDir, "learn-openrouter"))
        }
    }
}
