package dev.pfongkye.ideas.ai.ondevice

import kotlin.math.sqrt

/** A slice of samples, [start] inclusive and [end] exclusive. */
data class AudioChunk(val start: Int, val end: Int) {
    val length: Int get() = end - start
}

/**
 * Splits long audio for a model that accepts only short clips. Cuts fall on the quietest moment near
 * the end of a window, so words are rarely cut, and each chunk starts [OVERLAP_SECONDS] before the
 * previous one ended, so a cut word is heard whole at least once. [TranscriptMerge] removes the repeat.
 */
object AudioChunker {
    /**
     * The longest clip Gemma audio input takes: 30 s in the Google AI Edge Gallery
     * (MAX_AUDIO_CLIP_DURATION_SEC) and the Gemma 3n model card. Not read from a Gemma 4 source,
     * so it needs checking on a device.
     */
    const val MODEL_MAX_CLIP_SECONDS = 30.0

    /** Chunks stay under the model limit with margin for the overlap and the cut search. */
    const val MAX_CHUNK_SECONDS = 28.0
    const val OVERLAP_SECONDS = 1.0

    /** The cut is searched in the last part of the window. */
    const val SEARCH_SECONDS = 6.0
    private const val FRAME_SECONDS = 0.05

    /** Below this RMS (16-bit scale) a chunk is treated as silence and is not sent to the model. */
    const val SILENCE_RMS = 60.0

    fun plan(
        samples: ShortArray,
        sampleRate: Int = AudioPcm.TARGET_RATE,
        maxSeconds: Double = MAX_CHUNK_SECONDS,
        overlapSeconds: Double = OVERLAP_SECONDS,
        searchSeconds: Double = SEARCH_SECONDS,
    ): List<AudioChunk> {
        val max = (maxSeconds * sampleRate).toInt()
        val overlap = (overlapSeconds * sampleRate).toInt()
        val search = (searchSeconds * sampleRate).toInt().coerceAtMost(max / 2)
        val frame = (FRAME_SECONDS * sampleRate).toInt().coerceAtLeast(1)
        require(max > overlap + search) { "Window too small for the overlap and search" }
        if (samples.isEmpty()) return emptyList()
        val chunks = mutableListOf<AudioChunk>()
        var start = 0
        while (true) {
            val hardEnd = start + max
            if (hardEnd >= samples.size) {
                chunks += AudioChunk(start, samples.size)
                return chunks
            }
            val end = quietestPoint(samples, hardEnd - search, hardEnd, frame)
            chunks += AudioChunk(start, end)
            start = end - overlap
        }
    }

    /** The middle of the frame with the least energy in [from, to). */
    private fun quietestPoint(samples: ShortArray, from: Int, to: Int, frame: Int): Int {
        var bestStart = from
        var bestEnergy = Long.MAX_VALUE
        var i = from
        while (i + frame <= to) {
            var energy = 0L
            for (j in i until i + frame) energy += samples[j].toLong() * samples[j]
            if (energy < bestEnergy) {
                bestEnergy = energy
                bestStart = i
            }
            i += frame
        }
        return bestStart + frame / 2
    }

    fun isSilent(samples: ShortArray, chunk: AudioChunk): Boolean {
        if (chunk.length <= 0) return true
        var sum = 0.0
        for (i in chunk.start until chunk.end) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / chunk.length) < SILENCE_RMS
    }
}

/** 16-bit mono PCM in a WAV container, the form the Gallery sends to LiteRT-LM as audio bytes. */
object Wav {
    private const val HEADER_BYTES = 44

    fun encode(samples: ShortArray, start: Int, end: Int, sampleRate: Int = AudioPcm.TARGET_RATE): ByteArray {
        val dataBytes = (end - start) * 2
        val out = ByteArray(HEADER_BYTES + dataBytes)
        fun putInt(at: Int, v: Int) {
            for (k in 0..3) out[at + k] = (v shr (8 * k) and 0xFF).toByte()
        }
        fun putShort(at: Int, v: Int) {
            out[at] = (v and 0xFF).toByte()
            out[at + 1] = (v shr 8 and 0xFF).toByte()
        }
        "RIFF".forEachIndexed { i, c -> out[i] = c.code.toByte() }
        putInt(4, 36 + dataBytes)
        "WAVEfmt ".forEachIndexed { i, c -> out[8 + i] = c.code.toByte() }
        putInt(16, 16)
        putShort(20, 1) // PCM
        putShort(22, 1) // mono
        putInt(24, sampleRate)
        putInt(28, sampleRate * 2)
        putShort(32, 2)
        putShort(34, 16)
        "data".forEachIndexed { i, c -> out[36 + i] = c.code.toByte() }
        putInt(40, dataBytes)
        for (i in start until end) putShort(HEADER_BYTES + (i - start) * 2, samples[i].toInt())
        return out
    }
}

/** Joins the text of overlapping chunks and removes the words heard twice at each boundary. */
object TranscriptMerge {
    /** One repeated word is as likely to be speech ("very very") as an overlap, so two are required. */
    const val MIN_OVERLAP_WORDS = 2
    const val MAX_OVERLAP_WORDS = 12

    fun join(parts: List<String>): String = joinDetailed(parts).text

    /**
     * What one chunk added to the joined text. [droppedWords] repeated words were removed from its start.
     * [offset] is the character index in the joined text where its first kept word begins, or null when
     * the chunk added nothing (empty reply, or only repeated words).
     */
    data class Part(val droppedWords: Int, val offset: Int?)

    data class Joined(val text: String, val parts: List<Part>)

    /** Like [join], and also says where each chunk landed in the joined text, one [Part] per input. */
    fun joinDetailed(parts: List<String>): Joined {
        val result = mutableListOf<String>()
        var length = 0
        val placed = parts.map { part ->
            val words = part.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val dropped = if (words.isEmpty()) 0 else overlapWords(result, words)
            val kept = words.drop(dropped)
            val offset = if (kept.isEmpty()) null else if (result.isEmpty()) 0 else length + 1
            for (word in kept) {
                length += word.length + if (result.isEmpty()) 0 else 1
                result += word
            }
            Part(dropped, offset)
        }
        return Joined(result.joinToString(" "), placed)
    }

    /** The most words that end [previous] and also start [next], ignoring case and punctuation. */
    private fun overlapWords(previous: List<String>, next: List<String>): Int {
        val limit = minOf(MAX_OVERLAP_WORDS, previous.size, next.size)
        for (k in limit downTo MIN_OVERLAP_WORDS) {
            val tail = previous.takeLast(k).map(::normal)
            val head = next.take(k).map(::normal)
            if (tail == head) return k
        }
        return 0
    }

    private fun normal(word: String): String = word.lowercase().filter { it.isLetterOrDigit() }
}
