package dev.pfongkye.ideas.ai.ondevice

import java.io.File

/** Per-model flags kept in Settings. Kept as an interface so the store can be tested without Android. */
interface ModelPrefs {
    var allowMobileData: Boolean

    fun licenseAccepted(modelId: String): Boolean

    fun setLicenseAccepted(modelId: String, accepted: Boolean)

    /** The last benchmark result as JSON, or null. */
    fun lastBenchmarkJson(modelId: String): String?

    fun setLastBenchmarkJson(modelId: String, json: String?)
}

sealed interface ModelFileState {
    data object NotInstalled : ModelFileState

    /** A download was started and stopped. [bytes] is what is already on disk. */
    data class Partial(val bytes: Long) : ModelFileState

    data class Installed(val bytes: Long) : ModelFileState
}

/**
 * Where models live: `<root>/<model id>/<file name>`, with `<file name>.part` while downloading.
 * [root] is `noBackupFilesDir/models`, so models are never copied to a cloud backup.
 * Model ids and file names are validated by [ModelCatalogue], so they cannot contain path separators.
 */
class ModelStore(val root: File) {
    fun modelDir(model: CatalogueModel): File = File(root, model.id)

    fun installedFile(model: CatalogueModel): File = File(modelDir(model), model.fileName)

    fun partFile(model: CatalogueModel): File = File(modelDir(model), model.fileName + PART_SUFFIX)

    fun state(model: CatalogueModel): ModelFileState {
        val installed = installedFile(model)
        if (installed.isFile) return ModelFileState.Installed(installed.length())
        val part = partFile(model)
        if (part.isFile) return ModelFileState.Partial(part.length())
        return ModelFileState.NotInstalled
    }

    fun isInstalled(model: CatalogueModel): Boolean = state(model) is ModelFileState.Installed

    /** Deletes the installed file and any partial download of one model. Returns the bytes freed. */
    fun delete(model: CatalogueModel): Long {
        val dir = modelDir(model)
        val freed = sizeOf(dir)
        dir.deleteRecursively()
        return freed
    }

    /** Deletes every model, including partial downloads and folders of models no longer in the catalogue. */
    fun deleteAll(): Long {
        val freed = totalUsedBytes()
        root.listFiles()?.forEach { it.deleteRecursively() }
        return freed
    }

    /**
     * Deletes the folders of models that earlier versions offered and the catalogue no longer lists
     * (the Whisper models). Only the ids in [LEGACY_MODEL_IDS] are touched, so a folder of a model
     * from a newer catalogue is never removed. Returns the bytes freed.
     */
    fun removeLegacyModels(): Long {
        var freed = 0L
        for (id in LEGACY_MODEL_IDS) {
            val dir = File(root, id)
            if (!dir.exists()) continue
            freed += sizeOf(dir)
            dir.deleteRecursively()
        }
        return freed
    }

    /** Bytes used by all models and partial downloads. */
    fun totalUsedBytes(): Long = sizeOf(root)

    /** Bytes used by one model, partial files included. */
    fun usedBytes(model: CatalogueModel): Long = sizeOf(modelDir(model))

    private fun sizeOf(file: File): Long =
        if (file.isFile) file.length() else file.listFiles()?.sumOf { sizeOf(it) } ?: 0L

    companion object {
        const val PART_SUFFIX = ".part"

        /** Models removed from the catalogue: whisper.cpp was dropped in favour of Gemma audio. */
        val LEGACY_MODEL_IDS = setOf("whisper-tiny", "whisper-base", "whisper-small")
    }
}
