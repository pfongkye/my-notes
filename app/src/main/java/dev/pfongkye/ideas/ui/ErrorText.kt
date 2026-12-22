package dev.pfongkye.ideas.ui

import android.content.Context
import dev.pfongkye.ideas.R
import dev.pfongkye.ideas.ai.StoredError
import dev.pfongkye.ideas.ai.StructuringDiagnostics
import dev.pfongkye.ideas.ai.ondevice.DeviceInfo

/**
 * The text of the error saved with a capture, in the language of the app. Errors with a stable key
 * (see [StoredError]) are translated. Anything else, such as a provider message, is shown as it is.
 */
fun storedErrorText(context: Context, stored: String): String {
    val parsed = StoredError.parse(stored) ?: return stored
    val simple = simpleErrors[parsed.key]
    if (simple != null) return context.getString(simple)
    val locale = context.resources.configuration.locales[0]
    fun bytes(index: Int) = parsed.args.getOrNull(index)?.toLongOrNull()?.let { DeviceInfo.formatBytes(it, locale) } ?: "?"
    val name = parsed.args.getOrNull(0).orEmpty()
    return when (parsed.key) {
        "low_memory" -> {
            val base = context.getString(R.string.error_low_memory, name, bytes(1), bytes(2))
            val alternative = parsed.args.getOrNull(3).orEmpty()
            if (alternative.isEmpty()) base else base + " " + alternativeHint(context, alternative)
        }
        "low_memory_device" -> {
            val base = context.getString(R.string.error_low_memory_device, name, bytes(1), bytes(2))
            val alternative = parsed.args.getOrNull(3).orEmpty()
            if (alternative.isEmpty()) base else base + " " + alternativeHint(context, alternative)
        }
        else -> stored
    }
}

/** The technical details of a failed structuring, as plain text to read or copy, or null for any other error. */
fun storedErrorDetails(context: Context, stored: String): String? {
    val parsed = StoredError.parse(stored) ?: return null
    if (parsed.key != "invalid_output") return null
    val d = StructuringDiagnostics.fromArgs(parsed.args) ?: return null
    return context.getString(
        R.string.error_details_invalid_output,
        d.replyChars, d.endsWithBrace.toString(), d.estimatedTokensIn, d.estimatedTokensOut, d.inputChars,
        context.getString(if (d.retry) R.string.error_details_attempt_retry else R.string.error_details_attempt_first),
        d.head, d.tail,
    )
}

private fun alternativeHint(context: Context, name: String) = context.getString(
    R.string.error_low_memory_alternative,
    name,
    context.getString(R.string.settings_title),
    context.getString(R.string.settings_capability_image_reading),
)

private val simpleErrors = mapOf(
    "input_too_long" to R.string.error_input_too_long,
    "vision_unavailable" to R.string.error_vision_unavailable,
    "model_not_installed" to R.string.error_model_not_installed,
    "busy" to R.string.error_busy,
    "audio_decode" to R.string.error_audio_decode,
    "empty_transcript" to R.string.error_empty_transcript,
    "empty_content" to R.string.error_empty_content,
    "missing_media" to R.string.error_missing_media,
    "missing_audio" to R.string.error_missing_audio,
    "unexpected" to R.string.error_unexpected,
    "invalid_output" to R.string.error_invalid_output,
    StoredError.STOPPED to R.string.error_stopped,
)
