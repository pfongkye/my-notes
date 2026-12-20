package dev.pfongkye.ideas.ai

/**
 * Failure of an AI step. [retryable] tells the pipeline whether trying again later can help.
 * Messages are safe to show to the user: they never contain keys, transcripts or response bodies.
 */
sealed class AiException(message: String, val retryable: Boolean, cause: Throwable? = null) :
    Exception(message, cause) {

    /** The request was refused locally, before any network I/O. */
    class CloudBlocked(val reason: String) : AiException(reason, retryable = false)

    class MissingApiKey(val provider: Provider) :
        AiException("No API key is set for ${provider.name.lowercase()}", retryable = false)

    /** The provider answered with an HTTP error status. */
    class Http(val code: Int, retryable: Boolean) :
        AiException(httpMessage(code), retryable)

    class Network(cause: Throwable) : AiException("Network error, will retry", retryable = true, cause = cause)

    /** The provider answered, but the answer is unusable (blocked, refused, or not valid JSON). */
    class InvalidOutput(message: String) : AiException(message, retryable = false)

    class ModelNotInstalled(val capability: Capability) :
        AiException(
            "On-device ${capability.name.lowercase().replace('_', '-')} is not available: no model installed (see AI models)",
            retryable = false,
        )

    /** The phone has too little free memory to load the model now. Other apps may free some, so it is retried. */
    class OnDeviceLowMemory : AiException("Not enough free memory for the on-device model, will retry", retryable = true)

    /** A benchmark or another transcription holds the on-device model. Nothing was started. */
    class OnDeviceBusy : AiException("The on-device model is in use by another task", retryable = true)

    /** The loaded model cannot read images (its vision encoder did not start on this phone). */
    class OnDeviceVisionUnavailable : AiException("This phone cannot run the on-device image reader", retryable = false)

    /** The text is longer than the on-device model can structure in one go. */
    class OnDeviceInputTooLong : AiException("The capture is too long for on-device structuring", retryable = false)

    /** The recording could not be decoded to audio samples, or is longer than on-device transcription accepts. */
    class AudioDecode : AiException("The recording could not be decoded", retryable = false)

    class EmptyTranscript : AiException("No speech was detected in the recording", retryable = false)

    /** The recording is too big to send inline to the provider. */
    class AudioTooLarge : AiException("The recording is too large to send for transcription", retryable = false)

    /** A failure the app did not anticipate. The message is fixed so nothing sensitive leaks. */
    class Unexpected(cause: Throwable) : AiException("Processing failed unexpectedly", retryable = false, cause = cause)

    /** The image or PDF is too big to send inline to the provider. */
    class FileTooLarge : AiException("The file is too large to send for reading", retryable = false)

    /** The provider cannot read this file type. */
    class UnsupportedFile(mimeType: String) :
        AiException("This provider cannot read files of type $mimeType", retryable = false)

    /** Nothing readable was found in the capture. */
    class EmptyContent : AiException("No text was found in the capture", retryable = false)

    class MissingMedia : AiException("A media file of the capture is missing", retryable = false)

    class MissingAudio : AiException("The recording file is missing", retryable = false)

    private companion object {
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
