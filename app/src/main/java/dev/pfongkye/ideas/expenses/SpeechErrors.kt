package dev.pfongkye.ideas.expenses

import android.speech.SpeechRecognizer

/** Maps the error codes of the Android speech recogniser to what the expense sheet tells the user. */
object SpeechErrors {
    fun failureOf(error: Int): SpeechFailure = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> SpeechFailure.NO_MATCH
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechFailure.NO_PERMISSION
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED, SpeechRecognizer.ERROR_TOO_MANY_REQUESTS,
        -> SpeechFailure.NETWORK
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> SpeechFailure.LANGUAGE
        else -> SpeechFailure.OTHER
    }

    /** True when the on-device recogniser cannot serve this request and the default service may: missing language pack or service. */
    fun isOnDeviceUnusable(error: Int): Boolean = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
        error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT || error == SpeechRecognizer.ERROR_CLIENT
}
