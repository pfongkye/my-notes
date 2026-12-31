package dev.pfongkye.ideas.sync

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import java.io.IOException

/**
 * What goes wrong on one link, for one connection. The counts are per sender and independent of timing, so a test is
 * the same on every run: [cutAfterSends] closes the link once the named device has sent that many messages (the last one
 * is delivered), [flipByte] changes one byte of the n-th message (0 based) the named device sends.
 */
data class LinkFault(
    val cutAfterSends: Map<String, Int> = emptyMap(),
    val flipByte: Triple<String, Int, Int>? = null,
)

/**
 * Simulates the radio between named devices: each device has a [SyncTransport] view, [connect] hands the other end of a
 * new link to the peer's [SyncTransport.incoming]. Links are pairs of unbounded coroutine channels, delivering in order.
 * Sets [nextFault] to break the next link.
 */
class InMemoryTransport {
    private val incoming = HashMap<String, Channel<SyncChannel>>()
    private val advertised = HashMap<String, PeerEndpoint>()

    /** Applied to the next link that is opened, then cleared. */
    var nextFault: LinkFault? = null

    /** Makes the device [name] findable under [endpoint] and returns its transport. */
    fun attach(name: String, endpoint: PeerEndpoint): SyncTransport {
        advertised[name] = endpoint
        val queue = incoming.getOrPut(name) { Channel(Channel.UNLIMITED) }
        return object : SyncTransport {
            override fun peers(): Flow<PeerEndpoint> = kotlinx.coroutines.flow.flow { advertised.filterKeys { it != name }.values.forEach { emit(it) } }

            override suspend fun connect(peer: PeerEndpoint): SyncChannel {
                val target = advertised.entries.firstOrNull { it.value == peer }?.key ?: throw IOException("no such peer")
                val (mine, theirs) = link(name, target, nextFault.also { nextFault = null })
                incoming.getValue(target).send(theirs)
                return mine
            }

            override fun incoming(): Flow<SyncChannel> = queue.receiveAsFlow()
        }
    }

    /** Two connected ends: the first belongs to [from], the second to [to]. */
    fun link(from: String, to: String, fault: LinkFault? = null): Pair<SyncChannel, SyncChannel> {
        val ab = Channel<ByteArray>(Channel.UNLIMITED)
        val ba = Channel<ByteArray>(Channel.UNLIMITED)
        val state = LinkState(ab, ba)
        return End(from, ab, ba, state, fault) to End(to, ba, ab, state, fault)
    }

    private class LinkState(private val a: Channel<ByteArray>, private val b: Channel<ByteArray>) {
        @Volatile var closed = false

        fun close() {
            closed = true
            a.close()
            b.close()
        }
    }

    private class End(
        private val name: String,
        private val out: Channel<ByteArray>,
        private val inbound: Channel<ByteArray>,
        private val state: LinkState,
        private val fault: LinkFault?,
    ) : SyncChannel {
        private var sent = 0

        override suspend fun send(bytes: ByteArray) {
            if (state.closed) throw IOException("link closed")
            val index = sent++
            val copy = bytes.copyOf()
            fault?.flipByte?.takeIf { it.first == name && it.second == index }?.let { (_, _, offset) ->
                val at = (if (offset < 0) copy.size + offset else offset).coerceIn(0, copy.lastIndex)
                copy[at] = (copy[at].toInt() xor 0x01).toByte()
            }
            out.send(copy)
            val cut = fault?.cutAfterSends?.get(name)
            if (cut != null && sent >= cut) state.close()
        }

        override suspend fun receive(): ByteArray? = inbound.receiveCatching().getOrNull()

        override fun close() = state.close()
    }
}
