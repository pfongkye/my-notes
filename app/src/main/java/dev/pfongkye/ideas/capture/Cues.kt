package dev.pfongkye.ideas.capture

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.VibratorManager

/** Haptic and audible confirmation, so recording can start and stop without looking at the phone. */
class Cues(context: Context) {
    private val vibrator = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    private var tone: ToneGenerator? = runCatching {
        ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
    }.getOrNull()

    fun started() {
        vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
        tone?.startTone(ToneGenerator.TONE_PROP_ACK, TONE_MS)
    }

    fun stopped() {
        vibrator?.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK))
        tone?.startTone(ToneGenerator.TONE_PROP_PROMPT, TONE_MS)
    }

    fun release() {
        tone?.release()
        tone = null
    }

    private companion object {
        const val TONE_VOLUME = 60
        const val TONE_MS = 150
    }
}
