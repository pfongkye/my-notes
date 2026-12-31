package dev.pfongkye.ideas.sync

/**
 * A hybrid logical clock value: the version of an expense. It orders edits made on different phones without trusting
 * their clocks to agree. [wall] is a time in ms that never goes back, [counter] separates values with the same wall,
 * [node] (the device id) makes the order total.
 *
 * The string form `%013d-%04x-<node>` sorts as the clock does (fixed width numbers first, the node last), so SQL and
 * [String.compareTo] give the same answer as [compareTo]. A counter that would not fit four hex digits moves the wall
 * one ms forward instead, which keeps the width.
 */
data class Hlc(val wall: Long, val counter: Int, val node: String) : Comparable<Hlc> {
    init {
        require(wall >= 0 && counter in 0..MAX_COUNTER) { "invalid clock" }
    }

    override fun compareTo(other: Hlc): Int = compareValuesBy(this, other, Hlc::wall, Hlc::counter, Hlc::node)

    fun encode(): String = "%013d-%04x-%s".format(wall, counter, node)

    /**
     * The next value for an event at [now] ms, issued by [by]. Always greater than this one, even when [now] is
     * behind [wall] (a phone whose clock was set back): the wall stays and the counter grows.
     */
    fun tick(now: Long, by: String = node): Hlc = next(maxOf(wall, now), if (now > wall) 0 else counter + 1, by)

    /**
     * The value that follows this one (the local clock) after seeing [remote] at [now] ms. A remote wall more than
     * [MAX_FUTURE_MS] ahead of [now] is clamped to `now + MAX_FUTURE_MS`, so one phone with a wrong clock cannot push
     * every other clock years ahead.
     */
    fun receive(remote: Hlc, now: Long): Hlc {
        val r = minOf(remote.wall, now + MAX_FUTURE_MS)
        val w = maxOf(wall, r, now)
        val c = when {
            w == wall && w == r -> maxOf(counter, remote.counter) + 1
            w == wall -> counter + 1
            w == r -> remote.counter + 1
            else -> 0
        }
        return next(w, c, node)
    }

    companion object {
        const val MAX_COUNTER = 0xFFFF

        /** How far ahead of the local clock a received wall may be. */
        const val MAX_FUTURE_MS = 24L * 60 * 60 * 1000

        private fun next(wall: Long, counter: Int, node: String): Hlc =
            if (counter > MAX_COUNTER) Hlc(wall + 1, 0, node) else Hlc(wall, counter, node)

        /** The inverse of [encode], null when [text] is not a clock value (including the empty "never stamped"). */
        fun decode(text: String): Hlc? {
            val parts = text.split('-', limit = 3)
            if (parts.size != 3 || parts[0].length != 13 || parts[1].length != 4 || parts[2].isEmpty()) return null
            val wall = parts[0].toLongOrNull()?.takeIf { it >= 0 } ?: return null
            val counter = parts[1].toIntOrNull(16) ?: return null
            if (counter !in 0..MAX_COUNTER) return null
            return Hlc(wall, counter, parts[2])
        }
    }
}
