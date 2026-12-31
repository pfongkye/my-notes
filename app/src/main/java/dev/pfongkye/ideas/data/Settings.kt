package dev.pfongkye.ideas.data

import android.content.Context
import androidx.core.content.edit
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.AiConfig
import dev.pfongkye.ideas.ai.Capability
import dev.pfongkye.ideas.ai.ProcessingMode
import dev.pfongkye.ideas.ai.Provider
import dev.pfongkye.ideas.ai.ondevice.ImageSizing
import dev.pfongkye.ideas.ai.ondevice.LoadMarker
import dev.pfongkye.ideas.ai.ondevice.ModelPrefs
import dev.pfongkye.ideas.expenses.ExpenseGrouping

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

class Settings(context: Context) : AiConfig, ModelPrefs, LoadMarker {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** True when the user wants the headset button to start and stop recording. */
    var headsetTriggerEnabled: Boolean
        get() = prefs.getBoolean(KEY_HEADSET_TRIGGER, false)
        set(value) = prefs.edit { putBoolean(KEY_HEADSET_TRIGGER, value) }

    /** Ids of the optional modules the user switched on (see `AppModule`). Empty by default: the app is Notes only. */
    var enabledModuleIds: Set<String>
        get() = prefs.getStringSet(KEY_MODULES, emptySet()).orEmpty().toSet()
        private set(value) = prefs.edit { putStringSet(KEY_MODULES, value) }

    /** Switching a module off only hides it. Whatever data it stored is kept. */
    fun setModuleEnabled(id: String, enabled: Boolean) {
        enabledModuleIds = if (enabled) enabledModuleIds + id else enabledModuleIds - id
    }

    /** ISO 4217 code of the currency of the expenses, or null for the one of the phone's region. */
    var expenseCurrency: String?
        get() = prefs.getString(KEY_EXPENSE_CURRENCY, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_EXPENSE_CURRENCY) else putString(KEY_EXPENSE_CURRENCY, value) }

    /** How the expenses home groups the month list: by day or by category. */
    var expenseGrouping: ExpenseGrouping
        get() = ExpenseGrouping.fromName(prefs.getString(KEY_EXPENSE_GROUPING, null))
        set(value) = prefs.edit { putString(KEY_EXPENSE_GROUPING, value.name) }

    // Watched receipt folder, see `ReceiptFolderStore`.

    /** The tree uri of the folder to look for new receipts in, or null. */
    var receiptFolderUri: String?
        get() = prefs.getString(KEY_RECEIPT_FOLDER_URI, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_RECEIPT_FOLDER_URI) else putString(KEY_RECEIPT_FOLDER_URI, value) }

    /** Case-insensitive part of a file name a receipt must contain. Empty: every PDF and image. */
    var receiptFolderFilter: String
        get() = prefs.getString(KEY_RECEIPT_FOLDER_FILTER, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_RECEIPT_FOLDER_FILTER, value) }

    /** Whether the folder is also checked every 12 hours in the background. Off by default. */
    var receiptFolderAuto: Boolean
        get() = prefs.getBoolean(KEY_RECEIPT_FOLDER_AUTO, false)
        set(value) = prefs.edit { putBoolean(KEY_RECEIPT_FOLDER_AUTO, value) }

    var receiptFolderLastCheck: Long
        get() = prefs.getLong(KEY_RECEIPT_FOLDER_LAST_CHECK, 0)
        set(value) = prefs.edit { putLong(KEY_RECEIPT_FOLDER_LAST_CHECK, value) }

    /** Last result as "imported,duplicates,unsupported,failed", or null. */
    var receiptFolderLastResult: String?
        get() = prefs.getString(KEY_RECEIPT_FOLDER_LAST_RESULT, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_RECEIPT_FOLDER_LAST_RESULT) else putString(KEY_RECEIPT_FOLDER_LAST_RESULT, value) }

    /** Name of a `ReceiptFolderStatus`. */
    var receiptFolderStatus: String?
        get() = prefs.getString(KEY_RECEIPT_FOLDER_STATUS, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_RECEIPT_FOLDER_STATUS) else putString(KEY_RECEIPT_FOLDER_STATUS, value) }

    var receiptFolderSeen: Set<String>
        get() = prefs.getStringSet(KEY_RECEIPT_FOLDER_SEEN, emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet(KEY_RECEIPT_FOLDER_SEEN, value) }

    /** Language the speech-to-text step should expect. Stored now, used from M2. */
    var speechLanguage: LanguageChoice
        get() = LanguageChoice.fromName(prefs.getString(KEY_SPEECH_LANGUAGE, null))
        set(value) = prefs.edit { putString(KEY_SPEECH_LANGUAGE, value.name) }

    override val speechLanguageTag: String? get() = speechLanguage.tag

    /** The "Privacy: on-device only" switch. When on, nothing is sent to the cloud. */
    override var onDeviceOnly: Boolean
        get() = prefs.getBoolean(KEY_ON_DEVICE_ONLY, false)
        set(value) = prefs.edit { putBoolean(KEY_ON_DEVICE_ONLY, value) }

    /** OpenRouter only: route to endpoints that do not collect data. On by default. */
    override var openRouterDenyDataCollection: Boolean
        get() = prefs.getBoolean(KEY_OPENROUTER_DENY_DATA, true)
        set(value) = prefs.edit { putBoolean(KEY_OPENROUTER_DENY_DATA, value) }

    /**
     * The mode of [capability]. A step the user never set is CLOUD, as before, except voice filling of forms and
     * embeddings: they send the transcript and the field labels, or the text of every card, so nothing is sent until the
     * user chooses (see [hasChosenMode]). Nothing is
     * written for a new step, so the other steps keep exactly what they have.
     */
    override fun mode(capability: Capability): ProcessingMode =
        ProcessingMode.entries.firstOrNull { it.name == prefs.getString(modeKey(capability), null) }
            ?: if (capability == Capability.FORM_FILLING || capability == Capability.EMBEDDINGS || capability == Capability.ANSWERING) ProcessingMode.ON_DEVICE else ProcessingMode.CLOUD

    /** True once the user picked a mode for [capability], on the settings screen or by restoring a backup. */
    fun hasChosenMode(capability: Capability): Boolean = prefs.contains(modeKey(capability))

    fun setMode(capability: Capability, mode: ProcessingMode) =
        prefs.edit { putString(modeKey(capability), mode.name) }

    override fun provider(capability: Capability): Provider =
        Provider.fromName(prefs.getString(providerKey(capability), null))

    fun setProvider(capability: Capability, provider: Provider) =
        prefs.edit { putString(providerKey(capability), provider.name) }

    /** The built-in model of [capability] for [provider], from the `ai_defaults` resources. */
    fun defaultModel(capability: Capability, provider: Provider): String =
        appContext.getString(defaultModelRes(capability, provider))

    override fun model(capability: Capability, provider: Provider): String =
        prefs.getString(modelKey(capability, provider), null)?.takeIf { it.isNotBlank() }
            ?: appContext.getString(defaultModelRes(capability, provider))

    /** Blank resets to the default from `ai_defaults.xml`. */
    fun setModel(capability: Capability, provider: Provider, model: String) =
        prefs.edit {
            if (model.isBlank()) remove(modelKey(capability, provider)) else putString(modelKey(capability, provider), model.trim())
        }

    /**
     * The mode, provider and model the user confirmed for embeddings (see `EmbeddingConsent`), or null before the first
     * confirmation. Not restored from a backup: the user confirms again on a new phone.
     */
    var embeddingConsent: String?
        get() = prefs.getString(KEY_EMBEDDING_CONSENT, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_EMBEDDING_CONSENT) else putString(KEY_EMBEDDING_CONSENT, value) }

    /**
     * The embedding signature (`EmbeddingConsent.signature`) for which the user allowed expense data, bank draft labels
     * and receipt product names to be sent to the cloud embedding provider, or null. Not backed up, like the others.
     */
    var expenseSearchConsent: String?
        get() = prefs.getString(KEY_EXPENSE_SEARCH_CONSENT, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_EXPENSE_SEARCH_CONSENT) else putString(KEY_EXPENSE_SEARCH_CONSENT, value) }

    /** The cloud provider and model for which the user saw what Ask my ideas sends (see `AnsweringConsent`), or null. Not backed up. */
    var answeringConsent: String?
        get() = prefs.getString(KEY_ANSWERING_CONSENT, null)
        set(value) = prefs.edit { if (value == null) remove(KEY_ANSWERING_CONSENT) else putString(KEY_ANSWERING_CONSENT, value) }

    /** True while the user has paused the background embedding. Not backed up: a restore starts running again. */
    var embeddingPaused: Boolean
        get() = prefs.getBoolean(KEY_EMBEDDING_PAUSED, false)
        set(value) = prefs.edit { putBoolean(KEY_EMBEDDING_PAUSED, value) }

    /** Id of the model chosen for on-device image reading, or null for "Automatique". */
    var onDeviceImageModelId: String?
        get() = prefs.getString(KEY_IMAGE_MODEL, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit { if (value.isNullOrBlank()) remove(KEY_IMAGE_MODEL) else putString(KEY_IMAGE_MODEL, value) }

    /** How many PDF pages on-device image reading reads: 1, 3 or 6 (default). */
    var pdfPagesOnDevice: Int
        get() = prefs.getInt(KEY_PDF_PAGES, ImageSizing.MAX_PDF_PAGES).takeIf { it in ImageSizing.PDF_PAGE_CHOICES } ?: ImageSizing.MAX_PDF_PAGES
        set(value) = prefs.edit { if (value in ImageSizing.PDF_PAGE_CHOICES) putInt(KEY_PDF_PAGES, value) }

    /** Lets model downloads use mobile data. Off by default: models are large, so Wi-Fi only. */
    override var allowMobileData: Boolean
        get() = prefs.getBoolean(KEY_ALLOW_MOBILE_DATA, false)
        set(value) = prefs.edit { putBoolean(KEY_ALLOW_MOBILE_DATA, value) }

    override fun licenseAccepted(modelId: String): Boolean = prefs.getBoolean("model_license_$modelId", false)

    override fun setLicenseAccepted(modelId: String, accepted: Boolean) =
        prefs.edit { if (accepted) putBoolean("model_license_$modelId", true) else remove("model_license_$modelId") }

    /** The model file whose load started and did not finish, kept across a process death (see [LoadMarker]). */
    override var loadingPath: String?
        get() = prefs.getString(KEY_LOADING_MODEL, null)
        set(value) = prefs.edit(commit = true) { if (value == null) remove(KEY_LOADING_MODEL) else putString(KEY_LOADING_MODEL, value) }

    override fun lastBenchmarkJson(modelId: String): String? = prefs.getString("model_benchmark_$modelId", null)

    override fun setLastBenchmarkJson(modelId: String, json: String?) =
        prefs.edit { if (json == null) remove("model_benchmark_$modelId") else putString("model_benchmark_$modelId", json) }

    private fun modeKey(capability: Capability) = "ai_mode_${capability.name.lowercase()}"

    private fun providerKey(capability: Capability) = "ai_provider_${capability.name.lowercase()}"

    private fun modelKey(capability: Capability, provider: Provider) =
        "ai_model_${capability.name.lowercase()}_${provider.name.lowercase()}"

    private fun defaultModelRes(capability: Capability, provider: Provider): Int = when (provider) {
        Provider.GEMINI -> when (capability) {
            Capability.SPEECH_TO_TEXT -> R.string.ai_default_model_gemini_speech_to_text
            Capability.STRUCTURING -> R.string.ai_default_model_gemini_structuring
            Capability.IMAGE_READING -> R.string.ai_default_model_gemini_image_reading
            Capability.FORM_FILLING -> R.string.ai_default_model_gemini_form_filling
            Capability.EMBEDDINGS -> R.string.ai_default_model_gemini_embeddings
            Capability.ANSWERING -> R.string.ai_default_model_gemini_answering
        }
        Provider.OPENAI -> when (capability) {
            Capability.SPEECH_TO_TEXT -> R.string.ai_default_model_openai_speech_to_text
            Capability.STRUCTURING -> R.string.ai_default_model_openai_structuring
            Capability.IMAGE_READING -> R.string.ai_default_model_openai_image_reading
            Capability.FORM_FILLING -> R.string.ai_default_model_openai_form_filling
            Capability.EMBEDDINGS -> R.string.ai_default_model_openai_embeddings
            Capability.ANSWERING -> R.string.ai_default_model_openai_answering
        }
        Provider.OPENROUTER -> when (capability) {
            Capability.SPEECH_TO_TEXT -> R.string.ai_default_model_openrouter_speech_to_text
            Capability.STRUCTURING -> R.string.ai_default_model_openrouter_structuring
            Capability.IMAGE_READING -> R.string.ai_default_model_openrouter_image_reading
            Capability.FORM_FILLING -> R.string.ai_default_model_openrouter_form_filling
            Capability.EMBEDDINGS -> R.string.ai_default_model_openrouter_embeddings
            Capability.ANSWERING -> R.string.ai_default_model_openrouter_answering
        }
    }

    private companion object {
        const val KEY_OPENROUTER_DENY_DATA = "openrouter_deny_data_collection"
        const val KEY_ON_DEVICE_ONLY = "on_device_only"
        const val KEY_SPEECH_LANGUAGE = "speech_language"
        const val KEY_IMAGE_MODEL = "ondevice_image_model"
        const val KEY_PDF_PAGES = "ondevice_pdf_pages"
        const val KEY_LOADING_MODEL = "ondevice_loading_model"
        const val KEY_ALLOW_MOBILE_DATA = "models_allow_mobile_data"
        const val KEY_ANSWERING_CONSENT = "answering_consent"
        const val KEY_EMBEDDING_CONSENT = "embeddings_consent"
        const val KEY_EXPENSE_SEARCH_CONSENT = "expense_search_consent"
        const val KEY_EMBEDDING_PAUSED = "embeddings_paused"
        const val KEY_MODULES = "enabled_modules"
        const val KEY_EXPENSE_CURRENCY = "expense_currency"
        const val KEY_EXPENSE_GROUPING = "expense_grouping"
        const val KEY_RECEIPT_FOLDER_URI = "receipt_folder_uri"
        const val KEY_RECEIPT_FOLDER_FILTER = "receipt_folder_filter"
        const val KEY_RECEIPT_FOLDER_AUTO = "receipt_folder_auto"
        const val KEY_RECEIPT_FOLDER_LAST_CHECK = "receipt_folder_last_check"
        const val KEY_RECEIPT_FOLDER_LAST_RESULT = "receipt_folder_last_result"
        const val KEY_RECEIPT_FOLDER_STATUS = "receipt_folder_status"
        const val KEY_RECEIPT_FOLDER_SEEN = "receipt_folder_seen"
        const val KEY_HEADSET_TRIGGER = "headset_trigger_enabled"
    }
}
