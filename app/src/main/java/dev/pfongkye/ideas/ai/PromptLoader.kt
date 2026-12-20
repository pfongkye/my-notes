package dev.pfongkye.ideas.ai

import android.content.Context

/** A prompt file. [version] is the file name without extension, for example `structure.v1`. */
class Prompt(val version: String, val text: String) {
    /** Replaces `{{name}}` placeholders. */
    fun render(values: Map<String, String>): String =
        values.entries.fold(text) { acc, (name, value) -> acc.replace("{{$name}}", value) }
}

interface PromptLoader {
    fun load(name: String): Prompt
}

/** Reads versioned prompt files from `assets/prompts/<name>.txt`. */
class AssetPromptLoader(private val context: Context) : PromptLoader {
    override fun load(name: String): Prompt {
        val text = context.assets.open("prompts/$name.txt").bufferedReader().use { it.readText() }
        return Prompt(name, text.trim())
    }
}

object PromptNames {
    const val TRANSCRIBE = "transcribe.v1"
    const val TRANSCRIBE_ON_DEVICE = "transcribe-ondevice.v1"
    const val STRUCTURE = "structure.v2"
    const val READ_IMAGE = "read-image.v1"
    const val STRUCTURE_ON_DEVICE = "structure-ondevice.v1"
    const val READ_TEXT_ON_DEVICE = "read-image-text-ondevice.v2"
    const val READ_DIAGRAM_ON_DEVICE = "read-diagram-ondevice.v1"
    const val READ_DIAGRAM_RETRY_ON_DEVICE = "read-diagram-retry-ondevice.v1"
}
