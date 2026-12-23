package dev.pfongkye.ideas.data

import dev.pfongkye.ideas.embedding.VectorCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class VectorSearchTest {
    private fun unit(vararg v: Float) = VectorSearch.normalised(floatArrayOf(*v))!!

    private fun stored(id: String, vararg v: Float) = unit(*v).let { EmbeddingVector(id, it.size, VectorCodec.encode(it)!!) }

    @Test
    fun dotOfNormalisedVectorsIsTheCosine() {
        val a = unit(1f, 1f, 0f)
        val b = unit(1f, 0f, 0f)
        assertEquals(0.7071f, VectorSearch.dot(a, b), 1e-4f)
        assertEquals(1f, VectorSearch.dot(a, a), 1e-5f)
        assertEquals(0f, VectorSearch.dot(unit(1f, 0f), unit(0f, 1f)), 1e-6f)
        assertEquals(-1f, VectorSearch.dot(unit(1f, 0f), unit(-1f, 0f)), 1e-6f)
    }

    @Test
    fun dotOnStoredBytesMatchesDotOnArraysAndIgnoresAnotherSize() {
        val a = unit(0.3f, -0.5f, 0.8f)
        val b = unit(0.9f, 0.1f, -0.2f)
        assertEquals(VectorSearch.dot(a, b), VectorSearch.dot(a, VectorCodec.encode(b)!!), 1e-6f)
        assertEquals(0f, VectorSearch.dot(a, VectorCodec.encode(unit(1f, 2f))!!), 0f)
        assertEquals(0f, VectorSearch.dot(a, unit(1f, 2f)), 0f)
    }

    @Test
    fun normalisedRejectsEmptyZeroAndNonFinite() {
        assertEquals(null, VectorSearch.normalised(floatArrayOf()))
        assertEquals(null, VectorSearch.normalised(floatArrayOf(0f, 0f)))
        assertEquals(null, VectorSearch.normalised(floatArrayOf(1f, Float.NaN)))
        assertEquals(1f, VectorSearch.dot(unit(3f, 4f), unit(3f, 4f)), 1e-6f)
    }

    @Test
    fun topKKeepsTheBestInOrderWithAHeapOfSizeK() {
        val items = (1..100).map { ScoredCard("c%03d".format(it), it / 100f) }.shuffled(Random(1))
        val top = VectorSearch.topK(5, 0f, items.asSequence())
        assertEquals(listOf("c100", "c099", "c098", "c097", "c096"), top.map { it.cardId })
    }

    @Test
    fun topKAppliesTheThresholdAndHandlesFewerItemsThanK() {
        val items = listOf(ScoredCard("a", 0.9f), ScoredCard("b", 0.35f), ScoredCard("c", 0.2f), ScoredCard("d", Float.NaN))
        assertEquals(listOf("a", "b"), VectorSearch.topK(10, 0.35f, items.asSequence()).map { it.cardId })
        assertTrue(VectorSearch.topK(0, 0f, items.asSequence()).isEmpty())
        assertTrue(VectorSearch.topK(3, 0.95f, items.asSequence()).isEmpty())
    }

    @Test
    fun topKOrdersEqualScoresByCardId() {
        val items = listOf(ScoredCard("b", 0.5f), ScoredCard("c", 0.5f), ScoredCard("a", 0.5f))
        assertEquals(listOf("a", "b", "c"), VectorSearch.topK(3, 0f, items.asSequence()).map { it.cardId })
        assertEquals(listOf("a", "b"), VectorSearch.topK(2, 0f, items.asSequence()).map { it.cardId })
    }

    @Test
    fun nearestRanksByCosineAppliesFiltersThresholdAndSkipsOtherDimensions() {
        val vectors = listOf(
            stored("same", 1f, 0f, 0f),
            stored("close", 1f, 0.5f, 0f),
            stored("far", 0f, 1f, 0f),
            stored("wrongDim", 1f, 0f),
        )
        val query = floatArrayOf(10f, 0f, 0f)
        assertEquals(listOf("same", "close"), VectorSearch.nearest(query, vectors.asSequence(), null).map { it.cardId })
        assertEquals(listOf("close"), VectorSearch.nearest(query, vectors.asSequence(), setOf("close", "far")).map { it.cardId })
        assertEquals(listOf("same"), VectorSearch.nearest(query, vectors.asSequence(), null, minScore = 0.95f).map { it.cardId })
        assertEquals(listOf("same"), VectorSearch.nearest(query, vectors.asSequence(), null, k = 1).map { it.cardId })
        assertTrue(VectorSearch.nearest(floatArrayOf(0f, 0f, 0f), vectors.asSequence(), null).isEmpty())
    }

    @Test
    fun fusionPutsCardsHighInBothListsFirst() {
        // b is second in both lists: 2/62 beats the 1/61 of a (first in one list) and d (first in the other).
        // a and d tie, and the first list (keyword) wins the tie.
        assertEquals(listOf("b", "a", "d", "c"), VectorSearch.fuse(listOf(listOf("a", "b", "c"), listOf("d", "b"))))
    }

    @Test
    fun fusionScoresAreReciprocalRanks() {
        val fused = VectorSearch.fuse(listOf(listOf("a", "b"), listOf("b", "a")), k = 60)
        // a: 1/61 + 1/62, b: 1/62 + 1/61: equal, the first list decides.
        assertEquals(listOf("a", "b"), fused)
        // One list only keeps its order.
        assertEquals(listOf("x", "y", "z"), VectorSearch.fuse(listOf(listOf("x", "y", "z"), emptyList())))
        assertEquals(listOf("p", "q"), VectorSearch.fuse(listOf(emptyList(), listOf("p", "q"))))
        assertTrue(VectorSearch.fuse(emptyList()).isEmpty())
    }

    @Test
    fun fusionLetsAStrongSecondListLiftACardOverKeywordOnlyOnes() {
        val keyword = listOf("k1", "k2", "k3", "both")
        val meaning = listOf("both", "m1")
        val fused = VectorSearch.fuse(listOf(keyword, meaning))
        assertEquals("both", fused.first())
        assertEquals(setOf("k1", "k2", "k3", "both", "m1"), fused.toSet())
    }

    @Test
    fun fusionCountsACardOnceEvenIfAListRepeatsIt() {
        assertEquals(listOf("a", "b"), VectorSearch.fuse(listOf(listOf("a", "a", "b"))))
    }

    @Test
    fun fiveThousandCardsAreSearchedWellUnderALatencyBudget() {
        val rng = Random(42)
        val report = StringBuilder()
        for (dim in listOf(768, 1536)) {
            val vectors = List(5_000) { i ->
                val raw = FloatArray(dim) { rng.nextFloat() - 0.5f }
                EmbeddingVector("card$i", dim, VectorCodec.encode(raw)!!)
            }
            val query = FloatArray(dim) { rng.nextFloat() - 0.5f }
            val allowed = vectors.mapTo(HashSet()) { it.cardId }
            repeat(5) { VectorSearch.nearest(query, vectors.asSequence(), allowed, minScore = -1f) } // warm up the JIT
            val runs = 20
            val times = LongArray(runs)
            var found = 0
            for (r in 0 until runs) {
                val start = System.nanoTime()
                found = VectorSearch.nearest(query, vectors.asSequence(), allowed, minScore = -1f).size
                times[r] = System.nanoTime() - start
            }
            times.sort()
            val medianMs = times[runs / 2] / 1e6
            report.append("5000 x $dim: median %.1f ms, best %.1f ms, worst %.1f ms\n".format(medianMs, times[0] / 1e6, times[runs - 1] / 1e6))
            assertEquals(SemanticTuning.MAX_SEMANTIC_HITS, found)
            // A generous bound for a slow CI machine; the real figure is in the report below and in docs/decisions.md.
            assertTrue("5000 x $dim took $medianMs ms", medianMs < 1_000)
        }
        println("PERF " + report.toString().trim().replace("\n", " | "))
    }
}
