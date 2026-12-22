package dev.pfongkye.ideas.backup

import android.content.SharedPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The settings a backup carries. This is an allow-list: a key that is not named here is never exported or
 * restored, so a new secret or device specific key stays out until someone decides to add it.
 *
 * Left out on purpose: the chosen cloud provider and model (`ai_provider_*`, `ai_model_*`: a new phone may
 * have no key for them), API keys and the Hugging Face token (they live in the Keystore backed `secrets`
 * file, never in `settings`), `ondevice_loading_model` (path of an in-flight model load) and
 * `model_benchmark_*` (speed of this device).
 */
object SettingsAllowList {
    private val exact = setOf(
        "on_device_only",
        "speech_language",
        "enabled_modules",
        "headset_trigger_enabled",
        "ondevice_image_model",
        "ondevice_pdf_pages",
        "models_allow_mobile_data",
    )
    private val prefixes = listOf("ai_mode_", "model_license_")

    /** Words that must never appear in an exported key, even under an allowed prefix. */
    private val forbiddenWords = listOf("api_key", "token", "secret", "password", "credential", "loading", "benchmark")

    fun isAllowed(key: String): Boolean {
        val lower = key.lowercase()
        if (forbiddenWords.any { lower.contains(it) }) return false
        return key in exact || prefixes.any { key.startsWith(it) && key.length > it.length }
    }
}

/** One preference value. [type] is boolean, int, string or stringSet. */
@Serializable
data class SettingEntry(val key: String, val type: String, val value: String = "", val values: List<String> = emptyList())

@Serializable
data class SettingsFile(val entries: List<SettingEntry>)

/** Export and restore of the allow-listed settings. An interface so tests can use a fake. */
interface SettingsBackup {
    fun exportJson(): String

    /** Replaces the allow-listed settings with those in [json]. Other settings stay untouched. */
    fun restoreJson(json: String)
}

class PrefsSettingsBackup(private val prefs: SharedPreferences) : SettingsBackup {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    override fun exportJson(): String {
        val entries = prefs.all.entries.filter { SettingsAllowList.isAllowed(it.key) }.sortedBy { it.key }.mapNotNull { (key, v) ->
            when (v) {
                is Boolean -> SettingEntry(key, "boolean", v.toString())
                is Int -> SettingEntry(key, "int", v.toString())
                is String -> SettingEntry(key, "string", v)
                is Set<*> -> SettingEntry(key, "stringSet", values = v.filterIsInstance<String>().sorted())
                else -> null
            }
        }
        return json.encodeToString(SettingsFile.serializer(), SettingsFile(entries))
    }

    override fun restoreJson(json: String) {
        val file = this.json.decodeFromString(SettingsFile.serializer(), json)
        val editor = prefs.edit()
        prefs.all.keys.filter { SettingsAllowList.isAllowed(it) }.forEach { editor.remove(it) }
        for (e in file.entries) {
            if (!SettingsAllowList.isAllowed(e.key)) continue
            when (e.type) {
                "boolean" -> editor.putBoolean(e.key, e.value.toBoolean())
                "int" -> e.value.toIntOrNull()?.let { editor.putInt(e.key, it) }
                "string" -> editor.putString(e.key, e.value)
                "stringSet" -> editor.putStringSet(e.key, e.values.toSet())
            }
        }
        check(editor.commit()) { "settings not saved" }
    }
}
