package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioChunkerTest {
    private val rate = 16_000

    private fun loud(seconds: Double) = ShortArray((seconds * rate).toInt()) { if (it % 2 == 0) 3000 else -3000 }

    @Test
    fun shortAudioIsOneChunk() {
        val samples = loud(10.0)
        assertEquals(listOf(AudioChunk(0, samples.size)), AudioChunker.plan(samples))
        assertTrue(AudioChunker.plan(ShortArray(0)).isEmpty())
    }

    @Test
    fun chunksStayUnderTheModelLimitOverlapAndCoverEverything() {
        val samples = loud(100.0)
        val chunks = AudioChunker.plan(samples)
        assertTrue(chunks.size >= 4)
        assertEquals(0, chunks.first().start)
        assertEquals(samples.size, chunks.last().end)
        chunks.forEach { assertTrue(it.length <= AudioChunker.MAX_CHUNK_SECONDS * rate) }
        chunks.forEach { assertTrue(it.length <= AudioChunker.MODEL_MAX_CLIP_SECONDS * rate) }
        chunks.zipWithNext().forEach { (a, b) ->
            assertEquals((AudioChunker.OVERLAP_SECONDS * rate).toInt(), a.end - b.start)
        }
    }

    @Test
    fun cutsFallOnTheQuietestMomentOfTheSearchWindow() {
        val samples = loud(60.0)
        // A 0.2 s pause at 25 s lies in the search window of the first cut (22 s to 28 s).
        for (i in (25.0 * rate).toInt() until (25.2 * rate).toInt()) samples[i] = 0
        val first = AudioChunker.plan(samples).first()
        assertTrue(first.end >= (25.0 * rate).toInt() && first.end <= (25.2 * rate).toInt())
    }

    @Test
    fun silentChunksAreDetected() {
        val samples = ShortArray(5 * rate) { 5 }
        assertTrue(AudioChunker.isSilent(samples, AudioChunk(0, samples.size)))
        assertFalse(AudioChunker.isSilent(loud(1.0), AudioChunk(0, rate)))
        assertTrue(AudioChunker.isSilent(samples, AudioChunk(10, 10)))
    }

    @Test
    fun wavHasA44ByteHeaderAndLittleEndianSamples() {
        val wav = Wav.encode(shortArrayOf(1, -2, 3), 1, 3, 16_000)
        assertEquals(44 + 4, wav.size)
        assertEquals("RIFF", String(wav, 0, 4))
        assertEquals("WAVEfmt ", String(wav, 8, 8))
        assertEquals("data", String(wav, 36, 4))
        assertEquals(4, wav[40].toInt()) // data bytes
        assertEquals(36 + 4, wav[4].toInt()) // RIFF size
        assertEquals(1, wav[22].toInt()) // mono
        assertEquals(16_000, (wav[24].toInt() and 0xFF) or ((wav[25].toInt() and 0xFF) shl 8))
        assertArrayEquals(byteArrayOf(-2, -1, 3, 0), wav.copyOfRange(44, 48))
    }

    @Test
    fun downmixAveragesChannels() {
        assertArrayEquals(shortArrayOf(2, 6), AudioPcm.downmixToMono(shortArrayOf(1, 3, 5, 7), 2))
        val mono = shortArrayOf(1, 2)
        assertEquals(mono, AudioPcm.downmixToMono(mono, 1))
    }

    @Test
    fun resampleChangesLengthByTheRateRatio() {
        val samples = ShortArray(48_000) { (it % 100).toShort() }
        assertEquals(16_000, AudioPcm.resample(samples, 48_000).size)
        assertEquals(samples, AudioPcm.resample(samples, 16_000))
        assertArrayEquals(shortArrayOf(0, 5, 10, 15), AudioPcm.resample(shortArrayOf(0, 10, 20, 30), 8_000, 16_000).copyOf(4).let { shortArrayOf(it[0], it[1], it[2], it[3]) })
    }

    @Test
    fun mergeRemovesWordsHeardTwiceAtTheBoundary() {
        assertEquals(
            "we should build a solar bench in the park",
            TranscriptMerge.join(listOf("we should build a solar bench", "a solar bench in the park")),
        )
        assertEquals(
            "one two three four",
            TranscriptMerge.join(listOf("one two three", "Two, three! four")),
        )
    }

    @Test
    fun mergeKeepsASingleRepeatedWordAndSkipsEmptyParts() {
        assertEquals("it was very very good", TranscriptMerge.join(listOf("it was very", "very good")))
        assertEquals("a b c d", TranscriptMerge.join(listOf("a b", " ", "c d")))
        assertEquals("", TranscriptMerge.join(emptyList()))
    }

    @Test
    fun joinDetailedSaysWhereEachPartLandedAndWhatWasDropped() {
        val joined = TranscriptMerge.joinDetailed(listOf("we should build a solar bench", " ", "a solar bench in the park", "in the park"))
        assertEquals("we should build a solar bench in the park", joined.text)
        assertEquals(
            listOf(
                TranscriptMerge.Part(0, 0),
                TranscriptMerge.Part(0, null),
                TranscriptMerge.Part(3, "we should build a solar bench".length + 1),
                TranscriptMerge.Part(3, null),
            ),
            joined.parts,
        )
        assertEquals(TranscriptMerge.join(listOf("a b", "b c d")), TranscriptMerge.joinDetailed(listOf("a b", "b c d")).text)
    }
}
