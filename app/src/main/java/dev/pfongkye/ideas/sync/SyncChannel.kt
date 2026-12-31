package dev.pfongkye.ideas.sync

import kotlinx.coroutines.flow.Flow
import java.io.IOException

/**
 * A message pipe to one other phone. The engine (see [SyncSession]) knows nothing else about the radio, so the real
 * transport (Nearby Connections) and the in-memory one of the tests are interchangeable.
 *
 * Messages are whole byte arrays, delivered in order and unchanged or not at all. The engine does its own encryption
 * and authentication on top, so the link may be untrusted.
 */
interface SyncChannel {
    /** Sends one message. @throws IOException when the link is gone. */
    @Throws(IOException::class)
    suspend fun send(bytes: ByteArray)

    /** The next message, or null once the link is closed and everything sent before was delivered. */
    suspend fun receive(): ByteArray?

    /** Closes the link. The other side then reads null after the messages already sent. Safe to call twice. */
    fun close()
}

/** A phone seen nearby. [name] is `<householdTag>.<deviceId>` (see [SyncEndpointName]); [endpointId] is the transport's handle. */
data class PeerEndpoint(val endpointId: String, val name: String) {
    val householdTag: String? get() = SyncEndpointName.parse(name)?.first
    val deviceId: String? get() = SyncEndpointName.parse(name)?.second
}

/**
 * Finds the other phones and opens channels to them. The phone with the smaller device id calls [connect] and plays
 * [SyncRole.INITIATOR]; the other one takes the channel from [incoming] and plays [SyncRole.RESPONDER], so two phones
 * never open two links to each other at once.
 */
interface SyncTransport {
    /**
     * Starts the radio: makes this phone findable and starts looking for others. Nothing is found or accepted before.
     * @throws IOException when the radio cannot start (Bluetooth or Wi-Fi off, a permission missing).
     */
    @Throws(IOException::class)
    suspend fun open() = Unit

    /** Stops everything [open] started and closes every channel still open. Safe to call twice. */
    fun close() = Unit

    /** The phones advertising nearby, in the order they are seen. */
    fun peers(): Flow<PeerEndpoint>

    /** Opens a channel to [peer]. @throws IOException when it cannot. */
    @Throws(IOException::class)
    suspend fun connect(peer: PeerEndpoint): SyncChannel

    /** The channels other phones opened to this one. */
    fun incoming(): Flow<SyncChannel>
}

/** Builds the transport of one sync window for the household [tag] and this phone's [deviceId]. */
fun interface SyncTransportFactory {
    fun create(tag: String, deviceId: String): SyncTransport
}
