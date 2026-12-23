package dev.pfongkye.ideas.pdf.voice

import dev.pfongkye.ideas.capture.VoiceRecorder
import java.io.File

/** The phone microphone for [DictationRunner], through the same [VoiceRecorder] as the voice notes. Not run in JVM tests. */
class VoiceDictationRecorder(private val recorder: VoiceRecorder) : DictationRecorder {
    override fun start(file: File) = recorder.start(file)

    override fun stop(): Long? = recorder.stop()

    /** The peak amplitude since the last read, 0 to 1. Speech peaks well below full scale, so the scale is stretched. */
    override fun level(): Float = (recorder.maxAmplitude() / LOUD).coerceIn(0f, 1f)

    private companion object {
        const val LOUD = 12_000f
    }
}
