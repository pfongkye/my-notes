package dev.pfongkye.ideas.learn.settings

import dev.pfongkye.ideas.learn.profile.LearnerKind
import dev.pfongkye.ideas.learn.profile.LearnerProfile
import dev.pfongkye.ideas.learn.profile.ParentAction
import dev.pfongkye.ideas.learn.profile.ParentGate

/** What happened when the learning defaults of a profile were saved or reset (R28.2). */
sealed interface DefaultsEdit {
    data object Saved : DefaultsEdit

    /** Nothing was written: these values are outside their range. */
    data class Invalid(val fields: List<DefaultsField>) : DefaultsEdit

    /** Nothing was written: the parent gate of a child profile said no. */
    data object Denied : DefaultsEdit

    data object NoProfile : DefaultsEdit
}

/**
 * Changes the learning defaults of one profile. The values live in `learn_settings` under the `default.` keys, so no
 * schema change is needed. Changing a child profile goes through [ParentGate] (`CHANGE_CHILD_SETTINGS`), like every
 * other child setting. The gate allows everything until step 7.
 */
class LearnDefaultsEditor(private val settings: LearnSettingsStore, private val parentGate: ParentGate) {
    /** Saves [values] after checking every range. Nothing is written unless all values are valid and the gate allows. */
    suspend fun save(profileId: String, values: LearningDefaults): DefaultsEdit {
        val profile = settings.load(profileId)?.profile ?: return DefaultsEdit.NoProfile
        val invalid = values.invalidFields()
        if (invalid.isNotEmpty()) return DefaultsEdit.Invalid(invalid)
        if (!allowed(profile)) return DefaultsEdit.Denied
        settings.put(profileId, values.toRows())
        return DefaultsEdit.Saved
    }

    /** Writes the defaults of the profile kind again. */
    suspend fun reset(profileId: String): DefaultsEdit {
        val profile = settings.load(profileId)?.profile ?: return DefaultsEdit.NoProfile
        if (!allowed(profile)) return DefaultsEdit.Denied
        settings.put(profileId, LearningDefaults.forKind(profile.kind).toRows())
        return DefaultsEdit.Saved
    }

    private suspend fun allowed(profile: LearnerProfile) =
        profile.kind == LearnerKind.ADULT || parentGate.allow(ParentAction.CHANGE_CHILD_SETTINGS, profile)
}
