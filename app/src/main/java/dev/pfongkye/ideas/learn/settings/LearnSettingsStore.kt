package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.learn.data.LearnDao
import dev.pfongkye.ideas.learn.data.LearnSettingEntity
import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.toModel

/** Keys of `learn_settings`. Shipped keys are never renamed. */
object LearnSettingKeys {
    const val PRIVACY = "privacy"

    /** "true" once the user accepted the Allow cloud dialog while the global switch was on. */
    const val CLOUD_CONFIRMED = "privacy.cloud_confirmed"

    /** Name of the cloud provider whose first-use dialog was accepted. A different provider asks again (R27.2). */
    const val FIRST_USE_ACK = "cloud.first_use_provider"

    fun stepProvider(step: LearnStep) = "step.${step.key}.provider"

    fun stepModel(step: LearnStep) = "step.${step.key}.model"
}

/** What is stored for one profile, with the fallback to the defaults of its kind. */
class ProfileSettings(val profile: LearnerProfile, private val rows: Map<String, String>) {
    val privacy: ModulePrivacy get() = ModulePrivacy.fromName(rows[LearnSettingKeys.PRIVACY]) ?: ModulePrivacy.defaultFor(profile.kind)

    val cloudConfirmed: Boolean get() = rows[LearnSettingKeys.CLOUD_CONFIRMED] == "true"

    val firstUseProvider: String? get() = rows[LearnSettingKeys.FIRST_USE_ACK]

    fun step(step: LearnStep): StepChoice {
        val default = LearnRecommended.defaultFor(step, profile.kind)
        val provider = LearnProvider.fromName(rows[LearnSettingKeys.stepProvider(step)]) ?: return default
        return StepChoice(provider, rows[LearnSettingKeys.stepModel(step)].orEmpty())
    }

    val defaults: LearningDefaults get() = LearningDefaults.from(rows, profile.kind)
}

/** What happened when the privacy value was set. */
sealed interface PrivacyChange {
    data object Saved : PrivacyChange

    /** "Allow cloud" while the global switch is on: show the dialog, then call again with `confirmed = true`. Nothing changed. */
    data object NeedsConfirmation : PrivacyChange
}

/** Reads and writes the settings of the profiles. Suspend functions only: they touch the database. */
class LearnSettingsStore(private val dao: LearnDao) {
    suspend fun load(profileId: String): ProfileSettings? {
        val profile = dao.profile(profileId)?.toModel() ?: return null
        return ProfileSettings(profile, dao.settings(profileId).associate { it.key to it.value })
    }

    suspend fun put(profileId: String, values: Map<String, String>) {
        dao.putSettings(values.map { (key, value) -> LearnSettingEntity(profileId, key, value) })
    }

    suspend fun setStep(profileId: String, step: LearnStep, choice: StepChoice) {
        put(
            profileId,
            mapOf(
                LearnSettingKeys.stepProvider(step) to choice.provider.name,
                LearnSettingKeys.stepModel(step) to choice.model,
            ),
        )
    }

    /**
     * Stores the module privacy value of a profile. "Allow cloud" while [globalOnDeviceOnly] is on needs [confirmed]:
     * without it nothing is written. Any other value clears an earlier confirmation.
     */
    suspend fun setPrivacy(profileId: String, value: ModulePrivacy, globalOnDeviceOnly: Boolean, confirmed: Boolean): PrivacyChange {
        if (value == ModulePrivacy.ALLOW_CLOUD && globalOnDeviceOnly && !confirmed) return PrivacyChange.NeedsConfirmation
        val keep = value == ModulePrivacy.ALLOW_CLOUD && confirmed
        put(profileId, mapOf(LearnSettingKeys.PRIVACY to value.name))
        if (keep) put(profileId, mapOf(LearnSettingKeys.CLOUD_CONFIRMED to "true")) else dao.removeSetting(profileId, LearnSettingKeys.CLOUD_CONFIRMED)
        return PrivacyChange.Saved
    }

    suspend fun acknowledgeFirstCloudUse(profileId: String, providerName: String) {
        put(profileId, mapOf(LearnSettingKeys.FIRST_USE_ACK to providerName))
    }

    /** The rows a new profile of [kind] starts with: the learning defaults, the privacy value and the steps. */
    fun initialRows(kind: LearnerKind): Map<String, String> {
        val rows = LinkedHashMap<String, String>()
        rows.putAll(LearningDefaults.forKind(kind).toRows())
        rows[LearnSettingKeys.PRIVACY] = ModulePrivacy.defaultFor(kind).name
        for (step in LearnStep.entries) {
            val choice = LearnRecommended.defaultFor(step, kind)
            rows[LearnSettingKeys.stepProvider(step)] = choice.provider.name
            rows[LearnSettingKeys.stepModel(step)] = choice.model
        }
        return rows
    }
}
