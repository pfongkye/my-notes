package dev.pfongkye.ideas.backupspike

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpikeMathTest {
    @Test
    fun throughputIsBytesOverSeconds() {
        assertEquals(10_000_000L, SpikeMath.bytesPerSecond(20_000_000, 2_000_000_000))
        assertEquals(1_000L, SpikeMath.bytesPerSecond(500, 500_000_000))
    }

    @Test
    fun throughputWithNoTimeOrNoBytesIsZero() {
        assertEquals(0L, SpikeMath.bytesPerSecond(100, 0))
        assertEquals(0L, SpikeMath.bytesPerSecond(100, -5))
        assertEquals(0L, SpikeMath.bytesPerSecond(0, 1_000))
    }

    @Test
    fun megabytesUseTheLocaleSeparator() {
        assertEquals("20.0", SpikeMath.megabytes(20L * 1024 * 1024, Locale.US))
        assertEquals("1,5", SpikeMath.megabytes(1_572_864, Locale.FRANCE))
    }

    @Test
    fun sha256OfKnownInput() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", SpikeMath.sha256("abc".toByteArray()))
    }

    @Test
    fun sameHashIgnoresCaseAndDetectsDifference() {
        assertTrue(SpikeMath.sameHash("ABCDEF", "abcdef"))
        assertFalse(SpikeMath.sameHash("abcdef", "abcdee"))
    }

    @Test
    fun generatedFileHasTheRequestedSizeAndIsDeterministic() {
        val a = ByteArrayOutputStream()
        val b = ByteArrayOutputStream()
        val total = SpikeMath.CHUNK * 2L + 123
        val shaA = SpikeMath.generate(total, SpikeMath.SEED, a)
        val shaB = SpikeMath.generate(total, SpikeMath.SEED, b)
        assertEquals(total, a.size().toLong())
        assertTrue(a.toByteArray().contentEquals(b.toByteArray()))
        assertEquals(shaA, shaB)
        assertEquals(SpikeMath.sha256(a.toByteArray()), shaA)
    }

    @Test
    fun generatedBytesLookRandomAndDependOnTheSeed() {
        val out = ByteArrayOutputStream()
        SpikeMath.generate(64 * 1024, 1L, out)
        val distinct = out.toByteArray().toSet().size
        assertTrue("only $distinct distinct byte values", distinct > 250)
        assertFalse(SpikeMath.generate(1024, 1L, null) == SpikeMath.generate(1024, 2L, null))
    }

    @Test
    fun hashOnlyModeMatchesTheWrittenHash() {
        val out = ByteArrayOutputStream()
        val written = SpikeMath.generate(300_000, SpikeMath.SEED, out)
        assertEquals(written, SpikeMath.generate(300_000, SpikeMath.SEED, null))
    }

    @Test
    fun digestReadsTheWholeStreamAndReportsProgress() {
        val out = ByteArrayOutputStream()
        SpikeMath.generate(600_000, SpikeMath.SEED, out)
        val seen = mutableListOf<Long>()
        val (bytes, sha) = SpikeMath.digest(ByteArrayInputStream(out.toByteArray())) { seen += it }
        assertEquals(600_000L, bytes)
        assertEquals(SpikeMath.generate(600_000, SpikeMath.SEED, null), sha)
        assertEquals(600_000L, seen.last())
    }

    @Test
    fun aFlippedByteIsDetected() {
        val out = ByteArrayOutputStream()
        val written = SpikeMath.generate(100_000, SpikeMath.SEED, out)
        val data = out.toByteArray()
        data[50_000] = (data[50_000] + 1).toByte()
        val (_, sha) = SpikeMath.digest(ByteArrayInputStream(data))
        assertFalse(SpikeMath.sameHash(written, sha))
    }

    @Test
    fun progressCallbackCanStopTheGeneration() {
        var calls = 0
        try {
            SpikeMath.generate(SpikeMath.LARGE_BYTES, SpikeMath.SEED, null) { if (++calls == 3) throw IllegalStateException("stop") }
            org.junit.Assert.fail("expected a stop")
        } catch (_: IllegalStateException) {
        }
        assertEquals(3, calls)
    }

    @Test
    fun smallContentIsFixedText() {
        assertTrue(SpikeMath.smallContent().isNotEmpty())
        assertEquals(SpikeMath.sha256(SpikeMath.smallContent()), SpikeMath.sha256(SpikeMath.smallContent()))
    }
}
