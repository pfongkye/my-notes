package dev.pfongkye.ideas.learn.srs

import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Replays outputs recorded from py-fsrs 6.3.5 (see src/test/resources/learn/fsrs/generate_reference.py).
 * The CSV holds full double precision, so stability and difficulty are compared within [TOLERANCE] = 1e-9.
 * py-fsrs's own test uses abs=1e-4 for its two hard-coded values, those are checked too.
 */
class FsrsSchedulerTest {
    private class Step(
        val rating: Rating, val reviewSec: Long, val phase: CardPhase, val step: Int?,
        val stability: Double, val difficulty: Double, val dueSec: Long, val retrievability: Double,
    )

    private class Scenario(val config: FsrsConfig, val steps: MutableList<Step> = mutableListOf())

    private val t0 = Instant.parse("2022-11-29T12:30:00Z")

    private fun loadScenarios(): Map<String, Scenario> {
        val text = javaClass.getResourceAsStream("/learn/fsrs/fsrs-reference.csv")!!.bufferedReader().readText()
        val out = linkedMapOf<String, Scenario>()
        fun steps(s: String) = if (s.isEmpty()) emptyList() else s.split(";").map { Duration.ofSeconds(it.toLong()) }
        for (line in text.lines().filter { it.isNotBlank() && !it.startsWith("#") }) {
            val c = line.split(",")
            when (c[0]) {
                "S" -> out[c[1]] = Scenario(
                    FsrsConfig(
                        desiredRetention = c[2].toDouble(),
                        maximumIntervalDays = c[3].toInt(),
                        learningSteps = steps(c[4]),
                        relearningSteps = steps(c[5]),
                    ),
                )
                "R" -> out.getValue(c[1]).steps += Step(
                    Rating.entries.first { it.value == c[3].toInt() }, c[4].toLong(),
                    CardPhase.entries[c[5].toInt() - 1], c[6].toIntOrNull(),
                    c[7].toDouble(), c[8].toDouble(), c[9].toLong(), c[10].toDouble(),
                )
            }
        }
        return out
    }

    @Test
    fun replaysEveryPyFsrsScenarioWithinTolerance() {
        val scenarios = loadScenarios()
        assertEquals(10, scenarios.size)
        var checked = 0
        for ((name, sc) in scenarios) {
            val scheduler = FsrsScheduler(sc.config)
            var state = MemoryState.newCard(t0)
            for ((i, ref) in sc.steps.withIndex()) {
                val at = t0.plusSeconds(ref.reviewSec)
                state = scheduler.review(state, ref.rating, at).state
                val label = "$name step $i"
                assertEquals("$label phase", ref.phase, state.phase)
                assertEquals("$label step", ref.step, state.step)
                assertEquals("$label stability", ref.stability, state.stability!!, TOLERANCE)
                assertEquals("$label difficulty", ref.difficulty, state.difficulty!!, TOLERANCE)
                assertEquals("$label due", t0.plusSeconds(ref.dueSec), state.dueAt)
                assertEquals("$label retrievability", ref.retrievability, scheduler.retrievability(state, at.plus(Duration.ofDays(3))), TOLERANCE)
                checked++
            }
        }
        assertEquals(99, checked)
    }

    @Test
    fun matchesPyFsrsOwnTestIntervalsAndMemoState() {
        // tests/test_basic.py test_review_card: intervals in whole days, no fuzz.
        val scheduler = FsrsScheduler()
        val ratings = listOf(3, 3, 3, 3, 3, 3, 1, 1, 3, 3, 3, 3, 3).map { v -> Rating.entries.first { it.value == v } }
        var state = MemoryState.newCard(t0)
        var at = t0
        val days = ratings.map { r ->
            state = scheduler.review(state, r, at).state
            val d = Duration.between(state.lastReviewAt, state.dueAt).toDays()
            at = state.dueAt
            d
        }
        assertEquals(listOf(0L, 2, 11, 46, 163, 498, 0, 0, 2, 4, 7, 12, 21), days)

        // test_memo_state: stability 53.62691 and difficulty 6.3574867 with abs=1e-4.
        var s = MemoryState.newCard(t0)
        var when_ = t0
        val memo = listOf(Rating.Again, Rating.Good, Rating.Good, Rating.Good, Rating.Good, Rating.Good)
        for ((r, ivl) in memo.zip(listOf(0L, 0, 1, 3, 8, 21))) {
            when_ = when_.plus(Duration.ofDays(ivl))
            s = scheduler.review(s, r, when_).state
        }
        assertEquals(53.62691, s.stability!!, 1e-4)
        assertEquals(6.3574867, s.difficulty!!, 1e-4)
    }

    @Test
    fun repeatedEasyReviewsKeepDifficultyAtTheFloor() {
        // test_repeated_correct_reviews
        val scheduler = FsrsScheduler()
        var state = MemoryState.newCard(t0)
        repeat(10) { i -> state = scheduler.review(state, Rating.Easy, t0.plusNanos(i * 1000L)).state }
        assertEquals(1.0, state.difficulty!!, 0.0)
    }

    @Test
    fun learningStepsMatchPyFsrsTests() {
        val scheduler = FsrsScheduler()
        val good = scheduler.review(MemoryState.newCard(t0), Rating.Good, t0)
        assertEquals(CardPhase.Learning, good.state.phase)
        assertEquals(1, good.state.step)
        assertEquals(Duration.ofMinutes(10), good.interval)
        val again = scheduler.review(MemoryState.newCard(t0), Rating.Again, t0)
        assertEquals(Duration.ofMinutes(1), again.interval)
        val hard = scheduler.review(MemoryState.newCard(t0), Rating.Hard, t0)
        assertEquals(Duration.ofSeconds(330), hard.interval)
        val easy = scheduler.review(MemoryState.newCard(t0), Rating.Easy, t0)
        assertEquals(CardPhase.Review, easy.state.phase)
        assertNull(easy.state.step)
        assertTrue(easy.interval >= Duration.ofDays(1))
    }

    @Test
    fun noLearningStepsGivesADayIntervalAtOnce() {
        val s = FsrsScheduler(FsrsConfig(learningSteps = emptyList(), relearningSteps = emptyList()))
        val r = s.review(MemoryState.newCard(t0), Rating.Again, t0)
        assertEquals(CardPhase.Review, r.state.phase)
        assertTrue(r.interval >= Duration.ofDays(1))
    }

    @Test
    fun sameDayShortTermFlagOffRemovesSubDaySteps() {
        val s = FsrsScheduler(FsrsConfig(sameDayShortTerm = false))
        val r = s.review(MemoryState.newCard(t0), Rating.Good, t0)
        assertEquals(CardPhase.Review, r.state.phase)
        assertTrue(r.interval >= Duration.ofDays(1))
    }

    @Test
    fun lapsesCountAgainInReviewPhaseOnly() {
        val s = FsrsScheduler()
        var st = s.review(MemoryState.newCard(t0), Rating.Easy, t0).state
        assertEquals(0, st.lapses)
        st = s.review(st, Rating.Again, st.dueAt).state
        assertEquals(1, st.lapses)
        assertEquals(CardPhase.Relearning, st.phase)
        st = s.review(st, Rating.Again, st.dueAt).state
        assertEquals(1, st.lapses)
    }

    @Test
    fun higherDesiredRetentionGivesShorterIntervals() {
        fun firstInterval(retention: Double): Long {
            val s = FsrsScheduler(FsrsConfig(desiredRetention = retention))
            val st = s.review(MemoryState.newCard(t0), Rating.Easy, t0)
            return st.interval.toDays()
        }
        assertTrue(firstInterval(0.8) > firstInterval(0.9))
        assertTrue(firstInterval(0.9) > firstInterval(0.95))
    }

    @Test
    fun maximumIntervalCapsTheInterval() {
        val s = FsrsScheduler(FsrsConfig(maximumIntervalDays = 30))
        var st = MemoryState.newCard(t0)
        repeat(9) { st = s.review(st, Rating.Good, st.dueAt).state }
        assertEquals(30L, Duration.between(st.lastReviewAt, st.dueAt).toDays())
    }

    @Test
    fun invalidConfigIsRejected() {
        assertThrows { FsrsConfig(parameters = FsrsParameters.DEFAULT.drop(1)) }
        assertThrows { FsrsConfig(parameters = FsrsParameters.DEFAULT.toMutableList().also { it[4] = 50.0 }) }
        assertThrows { FsrsConfig(desiredRetention = 1.0) }
        assertThrows { FsrsConfig(maximumIntervalDays = 0) }
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected IllegalArgumentException")
    }

    @Test
    fun fuzzRangesMatchPyFsrsTest() {
        // test_fuzzed_interval_stays_in_fuzz_range: (interval, min, max)
        val s = FsrsScheduler(FsrsConfig(enableFuzz = true))
        for ((days, lo, hi) in listOf(Triple(3, 2, 4), Triple(10, 8, 12), Triple(30, 27, 33), Triple(100, 93, 107))) {
            assertEquals(lo to hi, s.fuzzRange(days))
        }
        // test_fuzzed_interval_edges: a 10 day interval, five equal slots.
        for ((r, expected) in listOf(0.0 to 8, 0.1999 to 8, 0.2 to 9, 0.7999 to 11, 0.8 to 12, 0.9999999 to 12)) {
            assertEquals("r=$r", expected, s.fuzzedDays(10, r))
        }
        assertEquals(2, s.fuzzedDays(2, 0.99))
    }

    @Test
    fun fuzzIsDeterministicForSeedKeyAndTimeAndVariesWithThem() {
        fun due(seed: Long, key: Long): Instant {
            val s = FsrsScheduler(FsrsConfig(enableFuzz = true, fuzzSeed = seed))
            var st = s.review(MemoryState.newCard(t0), Rating.Easy, t0).state
            st = s.review(st, Rating.Good, st.dueAt, key).state
            return s.review(st, Rating.Good, st.dueAt, key).state.dueAt
        }
        assertEquals(due(7, 1), due(7, 1))
        val all = (1L..40L).map { due(7, it) }.toSet()
        assertTrue("fuzz should spread intervals, got ${all.size} values", all.size > 1)
        assertNotEquals((1L..40L).map { due(7, it) }, (1L..40L).map { due(8, it) })
    }

    @Test
    fun fuzzedIntervalsStayInRangeAndNeverExceedMaximum() {
        val s = FsrsScheduler(FsrsConfig(enableFuzz = true, maximumIntervalDays = 100))
        val seen = (0..2000).map { s.fuzzedDays(100, it / 2000.0) }.toSet()
        assertTrue(seen.all { it in 93..100 })
        assertEquals(100, seen.max())
    }

    @Test
    fun fuzzIsOffByDefault() {
        val s = FsrsScheduler()
        var st = s.review(MemoryState.newCard(t0), Rating.Easy, t0).state
        st = s.review(st, Rating.Good, st.dueAt).state
        val interval = Duration.between(st.lastReviewAt, st.dueAt)
        assertEquals(0L, interval.toMillis() % Duration.ofDays(1).toMillis())
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
