package dev.pfongkye.ideas.ai.ondevice

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import dev.pfongkye.ideas.ai.AiException
import java.io.File
import java.io.IOException

/** Mono 16-bit samples at [sampleRate]. */
class PcmAudio(val samples: ShortArray, val sampleRate: Int) {
    val durationSeconds: Double get() = samples.size.toDouble() / sampleRate
}

/** Turns a recording into samples the speech model takes. A small interface so the engine code runs on the JVM. */
interface AudioDecoder {
    /** Returns mono 16 kHz samples. Throws [AiException.AudioDecode] when the file cannot be decoded. */
    fun decode(file: File): PcmAudio
}

/** Pure sample arithmetic, kept apart from MediaCodec so it is unit tested. */
object AudioPcm {
    const val TARGET_RATE = 16_000

    /** Averages interleaved [channels] into one. */
    fun downmixToMono(interleaved: ShortArray, channels: Int): ShortArray {
        if (channels <= 1) return interleaved
        val frames = interleaved.size / channels
        return ShortArray(frames) { i ->
            var sum = 0
            for (c in 0 until channels) sum += interleaved[i * channels + c]
            (sum / channels).toShort()
        }
    }

    /** Linear interpolation. Good enough for speech recognition, and exact when the rates match. */
    fun resample(samples: ShortArray, fromRate: Int, toRate: Int = TARGET_RATE): ShortArray {
        if (fromRate == toRate || samples.isEmpty()) return samples
        val outSize = (samples.size.toLong() * toRate / fromRate).toInt()
        val step = fromRate.toDouble() / toRate
        return ShortArray(outSize) { i ->
            val pos = i * step
            val index = pos.toInt()
            val frac = pos - index
            val a = samples[index.coerceAtMost(samples.lastIndex)].toInt()
            val b = samples[(index + 1).coerceAtMost(samples.lastIndex)].toInt()
            (a + (b - a) * frac).toInt().toShort()
        }
    }
}

/** Decodes AAC (or any audio track Android supports) with [MediaExtractor] and [MediaCodec]. Not run on the JVM. */
class MediaCodecAudioDecoder : AudioDecoder {
    override fun decode(file: File): PcmAudio {
        try {
            return decodeOrThrow(file)
        } catch (e: AiException) {
            throw e
        } catch (e: Exception) {
            throw AiException.AudioDecode()
        } catch (e: OutOfMemoryError) {
            throw AiException.AudioDecode()
        }
    }

    private fun decodeOrThrow(file: File): PcmAudio {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()

            var out = ShortArray(sampleRate * 60)
            var size = 0
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val deadline = System.nanoTime() + MAX_DECODE_NANOS
            while (!outputDone) {
                if (System.nanoTime() > deadline) throw IOException("decoder did not finish")
                if (!inputDone) {
                    val inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = decoder.getInputBuffer(inIndex)!!
                        val read = extractor.readSampleData(buffer, 0)
                        if (read < 0) {
                            decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inIndex, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val changed = decoder.outputFormat
                        sampleRate = changed.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = changed.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    outIndex >= 0 -> {
                        if (info.size > 0) {
                            val shorts = ShortArray(info.size / 2)
                            decoder.getOutputBuffer(outIndex)!!.apply {
                                position(info.offset)
                                limit(info.offset + info.size)
                            }.asShortBuffer().get(shorts)
                            val mono = AudioPcm.downmixToMono(shorts, channels)
                            if (size + mono.size > out.size) out = out.copyOf(maxOf(out.size * 2, size + mono.size))
                            mono.copyInto(out, size)
                            size += mono.size
                            if (size > MAX_DECODED_SECONDS.toLong() * sampleRate) throw AiException.AudioDecode()
                        }
                        decoder.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return PcmAudio(AudioPcm.resample(out.copyOf(size), sampleRate), AudioPcm.TARGET_RATE)
        } finally {
            try {
                codec?.stop()
            } catch (_: Exception) {
            }
            codec?.release()
            extractor.release()
        }
    }

    companion object {
        private const val TIMEOUT_US = 10_000L

        /** Longer recordings are refused rather than held in memory (about 58 MB at 16 kHz, 3 times that at 48 kHz, plus copies while growing). */
        const val MAX_DECODED_SECONDS = 30 * 60

        /** A codec that never signals end of stream must not hang the job. */
        private const val MAX_DECODE_NANOS = 5L * 60 * 1_000_000_000
    }
}
