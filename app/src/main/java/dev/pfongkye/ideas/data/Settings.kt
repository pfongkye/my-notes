package dev.pfongkye.ideas.data

import android.content.Context
import androidx.core.content.edit

/** A language preference. [tag] is a BCP-47 tag, or null to follow the device language. */
enum class LanguageChoice(val tag: String?) {
    AUTO(null),
    EN("en"),
    FR("fr");

    companion object {
        fun fromName(name: String?): LanguageChoice = entries.firstOrNull { it.name == name } ?: AUTO

        fun fromTag(tag: String?): LanguageChoice =
            entries.firstOrNull { it.tag != null && tag != null && tag.startsWith(it.tag) } ?: AUTO
    }
}

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** True when the user wants the headset button to start and stop recording. */
    var headsetTriggerEnabled: Boolean
        get() = prefs.getBoolean(KEY_HEADSET_TRIGGER, false)
        set(value) = prefs.edit { putBoolean(KEY_HEADSET_TRIGGER, value) }

    /** Language the speech-to-text step should expect. Stored now, used from M2. */
    var speechLanguage: LanguageChoice
        get() = LanguageChoice.fromName(prefs.getString(KEY_SPEECH_LANGUAGE, null))
        set(value) = prefs.edit { putString(KEY_SPEECH_LANGUAGE, value.name) }

    private companion object {
        const val KEY_SPEECH_LANGUAGE = "speech_language"
        const val KEY_HEADSET_TRIGGER = "headset_trigger_enabled"
    }
}
