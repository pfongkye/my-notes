package dev.pfongkye.ideas.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HlcTest {
    @Test
    fun encodeIsFixedWidthAndRoundTrips() {
        val h = Hlc(1_700_000_000_000, 0x1a, "dev-1-x")
        assertEquals("1700000000000-001a-dev-1-x", h.encode())
        assertEquals(h, Hlc.decode(h.encode()))
    }

    @Test
    fun decodeRejectsGarbageAndTheEmptyString() {
        assertNull(Hlc.decode(""))
        assertNull(Hlc.decode("abc"))
        assertNull(Hlc.decode("1700000000000-zzzz-n"))
        assertNull(Hlc.decode("1700000000000-0001-"))
    }

    @Test
    fun stringOrderIsClockOrder() {
        val clocks = listOf(
            Hlc(5, 0, "a"), Hlc(5, 0, "b"), Hlc(5, 1, "a"), Hlc(5, 0xFFFF, "a"), Hlc(6, 0, "a"), Hlc(1_700_000_000_000, 3, "a"),
        )
        assertEquals(clocks.sorted(), clocks.sortedBy { it.encode() })
        assertEquals(clocks, clocks.shuffled().sorted())
    }

    @Test
    fun tickMovesTheWallForwardAndResetsTheCounter() {
        assertEquals(Hlc(100, 0, "a"), Hlc(50, 7, "a").tick(100))
    }

    @Test
    fun tickWithASlowClockKeepsTheWallAndRaisesTheCounter() {
        val next = Hlc(100, 2, "a").tick(10)
        assertEquals(Hlc(100, 3, "a"), next)
        assertTrue(next > Hlc(100, 2, "a"))
        assertEquals(Hlc(100, 0, "b").tick(100, "b").node, "b")
    }

    @Test
    fun counterOverflowMovesTheWallInsteadOfBreakingTheWidth() {
        val next = Hlc(100, Hlc.MAX_COUNTER, "a").tick(0)
        assertEquals(Hlc(101, 0, "a"), next)
        assertEquals(13 + 1 + 4 + 1 + 1, next.encode().length)
    }

    @Test
    fun receiveIsAfterBothClocks() {
        val local = Hlc(100, 1, "a")
        val remote = Hlc(100, 5, "b")
        val merged = local.receive(remote, now = 50)
        assertEquals(Hlc(100, 6, "a"), merged)
        assertTrue(merged > local && merged > remote)
        assertEquals(Hlc(200, 0, "a"), local.receive(Hlc(100, 9, "b"), now = 200))
        assertEquals(Hlc(150, 4, "a"), local.receive(Hlc(150, 3, "b"), now = 120))
        assertEquals(Hlc(100, 2, "a"), local.receive(Hlc(90, 9, "b"), now = 80))
    }

    @Test
    fun receiveClampsAWallMoreThan24HoursAhead() {
        val now = 1_000_000L
        val day = 24L * 60 * 60 * 1000
        val merged = Hlc(now, 0, "a").receive(Hlc(now + 10 * day, 0, "b"), now)
        assertEquals(now + day, merged.wall)
        // One ms inside the limit is taken as it is.
        assertEquals(now + day - 1, Hlc(now, 0, "a").receive(Hlc(now + day - 1, 0, "b"), now).wall)
    }
}
