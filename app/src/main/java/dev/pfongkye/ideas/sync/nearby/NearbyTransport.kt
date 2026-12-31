package dev.pfongkye.ideas.sync.nearby

import dev.pfongkye.ideas.sync.PeerEndpoint
import dev.pfongkye.ideas.sync.SyncChannel
import dev.pfongkye.ideas.sync.SyncEndpointName
import dev.pfongkye.ideas.sync.SyncTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteBuffer
import java.util.TreeMap
import java.util.concurrent.ConcurrentHashMap

/**
 * [SyncTransport] over Nearby Connections, for one sync window. It has no Google class in it: [client] does the calls.
 *
 * - The endpoint name is `<householdTag>.<deviceId>` ([SyncEndpointName]). Endpoints of another tag, or of this phone,
 *   are not reported by [peers] and a connection asked by one is rejected, so only phones of our household are used.
 * - The phone with the smaller device id is the one that calls [connect] (the controller decides); the other accepts.
 *   Both sides accept every connection of our tag by themselves: the digits dialog of Nearby is not used, because the
 *   session authenticates with the household key (HMAC) before it sends any data.
 * - A channel carries BYTES payloads below [MAX_FRAME]. Each frame starts with a 4 byte counter and the receiver puts
 *   frames back in order, because the session cipher counts messages and Nearby does not promise the order of payloads.
 *   [SyncChannel.send] returns when the other phone received the payload, so a `close` right after the last message
 *   does not cut it off.
 * - [SyncChannel.receive] gives up after [idleTimeoutMs] without a message and then returns null (the session ends as
 *   interrupted), so a phone that walked away does not hold the window.
 * - [close] stops advertising, discovery and every connection (`stopAllEndpoints`) and releases the callbacks.
 *
 * [scope] runs the accept and reject calls that the callbacks start; it belongs to the caller and is cancelled by [close].
 */
class NearbyTransport(
    private val client: NearbyClient,
    private val tag: String,
    private val deviceId: String,
    private val scope: CoroutineScope,
    private val connectTimeoutMs: Long = CONNECT_TIMEOUT_MS,
    private val idleTimeoutMs: Long = IDLE_TIMEOUT_MS,
) : SyncTransport {
    private val found = Channel<PeerEndpoint>(Channel.UNLIMITED)
    private val arrived = Channel<SyncChannel>(Channel.UNLIMITED)
    private val seen = ConcurrentHashMap.newKeySet<String>()

    /** Connections that went through initiation and were accepted, with the channel once it exists. */
    private val connections = ConcurrentHashMap<String, NearbyChannel>()
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<NearbyChannel>>()
    private val abandoned = ConcurrentHashMap.newKeySet<String>()

    @Volatile private var closed = false

    private val endpointName = SyncEndpointName.of(tag, deviceId)

    private val listener = object : NearbyListener {
        override fun onEndpointFound(endpointId: String, name: String) {
            val (otherTag, otherId) = SyncEndpointName.parse(name) ?: return
            if (otherTag != tag || otherId == deviceId) return
            if (seen.add(endpointId)) found.trySend(PeerEndpoint(endpointId, name))
        }

        override fun onEndpointLost(endpointId: String) {
            seen.remove(endpointId)
        }

        override fun onConnectionInitiated(endpointId: String, name: String) {
            val parsed = SyncEndpointName.parse(name)
            val ours = parsed != null && parsed.first == tag && parsed.second != deviceId
            scope.launch {
                try {
                    if (ours && !closed) {
                        connections.computeIfAbsent(endpointId) { NearbyChannel(endpointId) }
                        client.accept(endpointId)
                    } else {
                        client.reject(endpointId)
                        waiting.remove(endpointId)?.completeExceptionally(IOException("Connection rejected"))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    connections.remove(endpointId)
                    waiting.remove(endpointId)?.completeExceptionally(e)
                }
            }
        }

        override fun onConnectionResult(endpointId: String, ok: Boolean) {
            if (!ok) {
                connections.remove(endpointId)?.remoteClosed()
                waiting.remove(endpointId)?.completeExceptionally(IOException("Connection refused"))
                return
            }
            val channel = connections[endpointId]
            if (channel == null || closed || endpointId in abandoned) {
                // A late result for a request we gave up on, or for a connection we never accepted.
                abandoned.remove(endpointId)
                connections.remove(endpointId)
                client.disconnect(endpointId)
                return
            }
            val waiter = waiting.remove(endpointId)
            if (waiter != null) {
                waiter.complete(channel)
            } else if (arrived.trySend(channel).isFailure) {
                channel.close()
            }
        }

        override fun onDisconnected(endpointId: String) {
            connections.remove(endpointId)?.remoteClosed()
            waiting.remove(endpointId)?.completeExceptionally(IOException("Disconnected"))
        }

        override fun onPayload(endpointId: String, bytes: ByteArray) {
            // Not from a connection we accepted: ignore it.
            connections[endpointId]?.deliver(bytes)
        }
    }

    override suspend fun open() {
        check(!closed) { "transport closed" }
        client.bind(listener)
        try {
            client.startAdvertising(endpointName)
            client.startDiscovery()
        } catch (e: Throwable) {
            // Whatever started must not keep running when the window never opened (including on cancel).
            close()
            throw e
        }
    }

    override fun peers(): Flow<PeerEndpoint> = found.receiveAsFlow()

    override fun incoming(): Flow<SyncChannel> = arrived.receiveAsFlow()

    override suspend fun connect(peer: PeerEndpoint): SyncChannel {
        if (closed) throw IOException("Transport closed")
        val id = peer.endpointId
        val waiter = CompletableDeferred<NearbyChannel>()
        waiting[id] = waiter
        try {
            client.requestConnection(endpointName, id)
            return withTimeoutOrNull(connectTimeoutMs) { waiter.await() } ?: run {
                abandoned.add(id)
                client.disconnect(id)
                throw IOException("Connection timed out")
            }
        } catch (e: Throwable) {
            waiting.remove(id)
            throw e
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        connections.values.forEach { it.remoteClosed() }
        connections.clear()
        waiting.values.forEach { it.completeExceptionally(IOException("Transport closed")) }
        waiting.clear()
        found.close()
        arrived.close()
        // Channels the session never took are dropped with the connections by stopAll.
        client.stopAll()
        scope.cancel()
    }

    /** One connection as a [SyncChannel]. Created when the connection is accepted, so early payloads are kept. */
    private inner class NearbyChannel(private val endpointId: String) : SyncChannel {
        private val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        private val pendingFrames = TreeMap<Int, ByteArray>()
        private var nextIn = 0
        private var nextOut = 0
        private val sendLock = Mutex()
        @Volatile private var done = false

        fun deliver(frame: ByteArray) {
            if (frame.size < HEADER) return
            val counter = ByteBuffer.wrap(frame, 0, HEADER).int
            val body = frame.copyOfRange(HEADER, frame.size)
            synchronized(pendingFrames) {
                if (counter < nextIn) return
                pendingFrames[counter] = body
                while (true) {
                    val next = pendingFrames.remove(nextIn) ?: break
                    nextIn++
                    inbox.trySend(next)
                }
                if (pendingFrames.size > MAX_REORDER) {
                    // More frames missing than a healthy link ever loses: end the session instead of buffering.
                    close()
                }
            }
        }

        /** The other side went away or the transport closed: what was received stays readable, then [receive] gives null. */
        fun remoteClosed() {
            done = true
            inbox.close()
        }

        override suspend fun send(bytes: ByteArray) {
            if (done) throw IOException("Channel closed")
            if (bytes.size + HEADER > MAX_FRAME) throw IOException("Message too large for one payload: ${bytes.size}")
            // The counter and the order of the calls to Nearby are decided together, so frames leave in counter order.
            sendLock.withLock {
                val frame = ByteBuffer.allocate(HEADER + bytes.size).putInt(nextOut++).put(bytes).array()
                try {
                    client.sendBytes(endpointId, frame)
                } catch (e: IOException) {
                    close()
                    throw e
                }
            }
        }

        override suspend fun receive(): ByteArray? {
            // Null is a closed link or a silent one; both end the session as interrupted.
            val message = withTimeoutOrNull(idleTimeoutMs) { inbox.receiveCatching().getOrNull() }
            if (message == null) close()
            return message
        }

        override fun close() {
            val first = !done
            done = true
            inbox.close()
            connections.remove(endpointId, this)
            if (first) client.disconnect(endpointId)
        }
    }

    companion object {
        /** Nearby allows 32 KB (ConnectionsClient.MAX_BYTES_DATA_SIZE = 32768) per BYTES payload; a frame is below it. */
        const val MAX_FRAME = 32 * 1024
        private const val HEADER = 4
        private const val MAX_REORDER = 64
        const val CONNECT_TIMEOUT_MS = 15_000L
        const val IDLE_TIMEOUT_MS = 60_000L
    }
}
