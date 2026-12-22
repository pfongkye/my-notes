package dev.pfongkye.ideas.ai

import dev.pfongkye.ideas.ai.ondevice.DeviceInfo
import java.util.Locale

/**
 * Failure of an AI step. [retryable] tells the pipeline whether trying again later can help.
 * Messages are safe to show to the user: they never contain keys, transcripts or response bodies.
 */
sealed class AiException(message: String, val retryable: Boolean, cause: Throwable? = null) :
    Exception(message, cause) {

    /**
     * A stable key for the UI to translate, or null for provider messages, which stay as they are.
     * [errorArgs] are the values the translated text needs.
     */
    open val errorKey: String? get() = null
    open val errorArgs: List<String> get() = emptyList()

    /** What is saved in `capture.error`: the key and arguments (see [StoredError]) or, without a key, the message. */
    fun toStoredError(): String = errorKey?.let { StoredError.encode(it, errorArgs) } ?: (message ?: "Processing failed")

    /** The request was refused locally, before any network I/O. */
    class CloudBlocked(val reason: String) : AiException(reason, retryable = false)

    class MissingApiKey(val provider: Provider) :
        AiException("No API key is set for ${provider.name.lowercase()}", retryable = false)

    /** The provider answered with an HTTP error status. */
    class Http(val code: Int, retryable: Boolean) :
        AiException(httpMessage(code), retryable)

    class Network(cause: Throwable) : AiException("Network error, will retry", retryable = true, cause = cause)

    /** The provider answered, but the answer is unusable (blocked, refused, or not valid JSON). */
    class InvalidOutput(message: String, val diagnostics: StructuringDiagnostics? = null) : AiException(message, retryable = false) {
        /** Only the on-device structurer attaches [diagnostics]. Provider messages stay as they are. */
        override val errorKey get() = diagnostics?.let { "invalid_output" }
        override val errorArgs get() = diagnostics?.toArgs().orEmpty()
    }

    class ModelNotInstalled(val capability: Capability) :
        AiException(
            "On-device ${capability.name.lowercase().replace('_', '-')} is not available: no model installed (see AI models)",
            retryable = false,
        ) {
        override val errorKey get() = "model_not_installed"
        override val errorArgs get() = listOf(capability.name)
    }

    /**
     * The model does not fit in memory now. [reason] tells why. Other apps may free memory, so it is retried,
     * except when the phone is too small. The message has numbers and no promise of a retry, because it is
     * what stays on the capture when the retries are over. [alternativeName] is a smaller installed model that fits.
     */
    class OnDeviceLowMemory(
        val modelName: String,
        val availableBytes: Long,
        val neededBytes: Long,
        val reason: LowMemoryReason,
        val alternativeName: String? = null,
    ) : AiException(
        "Not enough memory for $modelName: ${englishBytes(availableBytes)} available, about ${englishBytes(neededBytes)} needed",
        retryable = reason != LowMemoryReason.DEVICE_TOO_SMALL,
    ) {
        override val errorKey get() = if (reason == LowMemoryReason.DEVICE_TOO_SMALL) "low_memory_device" else "low_memory"
        override val errorArgs get() = listOf(modelName, availableBytes.toString(), neededBytes.toString(), alternativeName.orEmpty())
    }

    /** A benchmark or another transcription holds the on-device model. Nothing was started. */
    class OnDeviceBusy : AiException("The on-device model is in use by another task", retryable = true) {
        override val errorKey get() = "busy"
    }

    /** The loaded model cannot read images (its vision encoder did not start on this phone). */
    class OnDeviceVisionUnavailable : AiException("This phone cannot run the on-device image reader", retryable = false) {
        override val errorKey get() = "vision_unavailable"
    }

    /** The text is longer than the on-device model can structure in one go. */
    class OnDeviceInputTooLong : AiException("The capture is too long for on-device structuring", retryable = false) {
        override val errorKey get() = "input_too_long"
    }

    /** The recording could not be decoded to audio samples, or is longer than on-device transcription accepts. */
    class AudioDecode : AiException("The recording could not be decoded", retryable = false) {
        override val errorKey get() = "audio_decode"
    }

    class EmptyTranscript : AiException("No speech was detected in the recording", retryable = false) {
        override val errorKey get() = "empty_transcript"
    }

    /** The recording is too big to send inline to the provider. */
    class AudioTooLarge : AiException("The recording is too large to send for transcription", retryable = false)

    /** A failure the app did not anticipate. The message is fixed so nothing sensitive leaks. */
    class Unexpected(cause: Throwable) : AiException("Processing failed unexpectedly", retryable = false, cause = cause) {
        override val errorKey get() = "unexpected"
    }

    /** The image or PDF is too big to send inline to the provider. */
    class FileTooLarge : AiException("The file is too large to send for reading", retryable = false)

    /** The provider cannot read this file type. */
    class UnsupportedFile(mimeType: String) :
        AiException("This provider cannot read files of type $mimeType", retryable = false)

    /** Nothing readable was found in the capture. */
    class EmptyContent : AiException("No text was found in the capture", retryable = false) {
        override val errorKey get() = "empty_content"
    }

    class MissingMedia : AiException("A media file of the capture is missing", retryable = false) {
        override val errorKey get() = "missing_media"
    }

    class MissingAudio : AiException("The recording file is missing", retryable = false) {
        override val errorKey get() = "missing_audio"
    }

    private companion object {
        fun englishBytes(value: Long) = DeviceInfo.formatBytes(value, Locale.ROOT)

        fun httpMessage(code: Int): String = when (code) {
            400 -> "The provider rejected the request (HTTP 400)"
            401, 403 -> "The provider refused the API key (HTTP $code)"
            404 -> "The provider does not know this model or endpoint (HTTP 404)"
            408 -> "The provider timed out (HTTP 408)"
            429 -> "The provider is rate limiting requests (HTTP 429)"
            in 500..599 -> "The provider had a server error (HTTP $code)"
            else -> "The provider returned HTTP $code"
        }
    }
}

/** Why a model was not loaded for lack of memory. */
enum class LowMemoryReason {
    /** The phone has less memory in total than the model needs. Retrying cannot help. */
    DEVICE_TOO_SMALL,

    /** The free memory is too low now. Closing other apps can help. */
    LOW_FREE_MEMORY,

    /** The app was killed while it loaded this model, and the free memory has not grown since. */
    LOAD_INTERRUPTED,
}

/**
 * The text saved in `capture.error` for an error with a stable key: `ERR:key|arg|arg`. The UI translates
 * it. Anything else stored there (provider messages, older rows) is shown as it is. This avoids a schema change.
 */
object StoredError {
    private const val PREFIX = "ERR:"

    /** Key of the error left by the Stop button. */
    const val STOPPED = "stopped"

    data class Parsed(val key: String, val args: List<String>)

    fun encode(key: String, args: List<String> = emptyList()): String =
        (listOf(key) + args).joinToString("|", prefix = PREFIX) { it.replace('|', '/') }

    fun parse(stored: String?): Parsed? {
        if (stored == null || !stored.startsWith(PREFIX)) return null
        val parts = stored.removePrefix(PREFIX).split('|')
        return Parsed(parts.first(), parts.drop(1))
    }
}

/**
 * What is known about a structuring reply that could not be read, for the "Technical details" of a failed capture.
 * Sizes and a short start and end of the reply only: enough to see whether the model was cut off. The token
 * counts are estimates (about 4 characters per token).
 */
data class StructuringDiagnostics(
    val replyChars: Int,
    val endsWithBrace: Boolean,
    val estimatedTokensIn: Int,
    val estimatedTokensOut: Int,
    val inputChars: Int,
    val head: String,
    val tail: String,
    val retry: Boolean = false,
) {
    fun toArgs(): List<String> = listOf(
        replyChars.toString(), endsWithBrace.toString(), estimatedTokensIn.toString(), estimatedTokensOut.toString(),
        inputChars.toString(), head.oneLine(), tail.oneLine(), retry.toString(),
    )

    /** The line written to Logcat. It has no content of the capture. */
    fun logLine(): String =
        "structuring reply unreadable: retry=$retry replyChars=$replyChars endsWithBrace=$endsWithBrace " +
            "inputChars=$inputChars estTokensIn=$estimatedTokensIn estTokensOut=$estimatedTokensOut"

    companion object {
        const val SNIPPET_CHARS = 150

        fun of(reply: String, prompt: String, inputChars: Int, retry: Boolean) = StructuringDiagnostics(
            replyChars = reply.length,
            endsWithBrace = reply.trimEnd().endsWith("}"),
            estimatedTokensIn = estimateTokens(prompt),
            estimatedTokensOut = estimateTokens(reply),
            inputChars = inputChars,
            head = reply.take(SNIPPET_CHARS),
            tail = reply.takeLast(SNIPPET_CHARS),
            retry = retry,
        )

        fun estimateTokens(text: String) = (text.length + 3) / 4

        fun fromArgs(args: List<String>): StructuringDiagnostics? {
            if (args.size < 7) return null
            return StructuringDiagnostics(
                replyChars = args[0].toIntOrNull() ?: return null,
                endsWithBrace = args[1].toBoolean(),
                estimatedTokensIn = args[2].toIntOrNull() ?: return null,
                estimatedTokensOut = args[3].toIntOrNull() ?: return null,
                inputChars = args[4].toIntOrNull() ?: return null,
                head = args[5],
                tail = args[6],
                retry = args.getOrNull(7).toBoolean(),
            )
        }

        private fun String.oneLine() = replace(Regex("\\s+"), " ")
    }
}
