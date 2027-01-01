package dev.pfongkye.ideas.learn

import android.content.Context
import androidx.room.Room
import dev.pfongkye.ideas.ai.CloudGateway
import dev.pfongkye.ideas.ai.KeyTestResult
import dev.pfongkye.ideas.ai.KeyTester
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.SecretStore
import dev.pfongkye.ideas.learn.data.LearnDatabase
import dev.pfongkye.ideas.learn.profile.AlwaysAllowParentGate
import dev.pfongkye.ideas.learn.profile.LearnProfiles
import dev.pfongkye.ideas.learn.profile.ParentGate
import dev.pfongkye.ideas.learn.settings.CloudAllowed
import dev.pfongkye.ideas.learn.settings.LearnAiConfig
import dev.pfongkye.ideas.learn.settings.LearnAiGate
import dev.pfongkye.ideas.learn.settings.LearnPrivacy
import dev.pfongkye.ideas.learn.settings.LearnSecrets
import dev.pfongkye.ideas.learn.settings.LearnSettingsStore
import okhttp3.OkHttpClient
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
    val parentGate: ParentGate = AlwaysAllowParentGate,
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build(),
) {
    val settings = LearnSettingsStore(db.dao())
    val profiles = LearnProfiles(db, settings)
    val secrets = LearnSecrets(notesSecrets)
    val gate = LearnAiGate(settings, readGlobalOnDeviceOnly, hasKey = { secrets.has(it) })

    fun globalOnDeviceOnly(): Boolean = readGlobalOnDeviceOnly()

    fun copyKeysFromNotes(): Int = secrets.copyFrom(notesSecrets)

    /**
     * Checks the Learn key of [provider] with the same metadata request as the Notes key test, through a gateway that
     * uses the Learn keys and the privacy value of [profileId]. Blocked (nothing sent) when Learn may not use the cloud.
     */
    suspend fun testKey(profileId: String, provider: Provider): KeyTestResult {
        val profile = settings.load(profileId)
        val allowed = profile != null &&
            LearnPrivacy.resolve(profile.privacy, globalOnDeviceOnly(), profile.cloudConfirmed) is CloudAllowed.Yes
        val config = LearnAiConfig(onDeviceOnly = !allowed, provider = provider, model = "")
        return KeyTester(CloudGateway(client, config, secrets)).test(provider)
    }

    /** Deletes every Learn row (R22.2). Other databases and the Learn keys stay. */
    suspend fun deleteAllData() = profiles.deleteAll()

    companion object {
        fun open(context: Context, notesSecrets: SecretStore, globalOnDeviceOnly: () -> Boolean): LearnComponents {
            val db = Room.databaseBuilder(context.applicationContext, LearnDatabase::class.java, LearnDatabase.FILE_NAME)
                .addMigrations(*LearnDatabase.MIGRATIONS)
                .build()
            return LearnComponents(db, notesSecrets, globalOnDeviceOnly)
        }
    }
}
