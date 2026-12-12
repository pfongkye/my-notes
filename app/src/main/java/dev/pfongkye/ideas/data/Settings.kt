package dev.pfongkye.ideas.data

import android.content.Context
import androidx.core.content.edit

class Settings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** True when the user wants the headset button to start and stop recording. */
    var headsetTriggerEnabled: Boolean
        get() = prefs.getBoolean(KEY_HEADSET_TRIGGER, false)
        set(value) = prefs.edit { putBoolean(KEY_HEADSET_TRIGGER, value) }

    private companion object {
        const val KEY_HEADSET_TRIGGER = "headset_trigger_enabled"
    }
}
