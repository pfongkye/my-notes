package dev.pfongkye.ideas.sync.nearby

import java.io.IOException

/**
 * The few Nearby Connections calls the transport needs, in our own words. The real implementation ([GmsNearbyClient])
 * only translates; every decision (who connects, which endpoints are ours, framing, timeouts) is in [NearbyTransport],
 * which a test drives with a fake of this interface because no radio is available there.
 *
 * All calls may be made from any coroutine. Callbacks of [NearbyListener] come on the main thread and must not block.
 */
interface NearbyClient {
    /** Where the callbacks go. Set before [startAdvertising]. */
    fun bind(listener: NearbyListener)

    /** Makes this phone visible as [name] (P2P_CLUSTER). Already advertising counts as success. @throws IOException */
    @Throws(IOException::class)
    suspend fun startAdvertising(name: String)

    /** Starts looking for advertisers of the same service. Already discovering counts as success. @throws IOException */
    @Throws(IOException::class)
    suspend fun startDiscovery()

    /** Asks the endpoint to connect. The outcome comes through [NearbyListener]. @throws IOException when it cannot be asked. */
    @Throws(IOException::class)
    suspend fun requestConnection(name: String, endpointId: String)

    @Throws(IOException::class)
    suspend fun accept(endpointId: String)

    @Throws(IOException::class)
    suspend fun reject(endpointId: String)

    /** Sends one BYTES payload and returns once the other phone has it. @throws IOException when it failed or never arrived. */
    @Throws(IOException::class)
    suspend fun sendBytes(endpointId: String, bytes: ByteArray)

    /** Drops one connection. */
    fun disconnect(endpointId: String)

    /** Stops advertising, discovery and every connection. After this the client is idle until it is started again. */
    fun stopAll()
}

/** What the radio reports. [name] is the endpoint name given to [NearbyClient.startAdvertising] by the other phone. */
interface NearbyListener {
    fun onEndpointFound(endpointId: String, name: String)

    fun onEndpointLost(endpointId: String)

    /** A connection was asked for (by us or by the other phone) and waits for [NearbyClient.accept] or reject. */
    fun onConnectionInitiated(endpointId: String, name: String)

    fun onConnectionResult(endpointId: String, ok: Boolean)

    fun onDisconnected(endpointId: String)

    fun onPayload(endpointId: String, bytes: ByteArray)
}
