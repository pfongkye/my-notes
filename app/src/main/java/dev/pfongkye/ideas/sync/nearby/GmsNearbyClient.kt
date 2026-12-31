package dev.pfongkye.ideas.sync.nearby

import android.content.Context
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The only class that touches the Nearby Connections API. It translates calls and callbacks and decides nothing (see
 * [NearbyTransport]). Strategy P2P_CLUSTER lets several phones connect to each other, which relaying needs.
 *
 * A failed call becomes an [IOException] carrying the Nearby status name, so callers never see an `ApiException`.
 */
class GmsNearbyClient(
    private val client: ConnectionsClient,
    private val serviceId: String = SERVICE_ID,
    private val sendTimeoutMs: Long = SEND_TIMEOUT_MS,
) : NearbyClient {
    constructor(context: Context) : this(Nearby.getConnectionsClient(context.applicationContext))

    @Volatile private var listener: NearbyListener? = null

    /** Outgoing payloads that were not confirmed yet: payload id to the endpoint and the outcome. */
    private val sending = ConcurrentHashMap<Long, Pair<String, CompletableDeferred<Boolean>>>()

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
            listener?.onConnectionInitiated(endpointId, info.endpointName)
        }

        override fun onConnectionResult(endpointId: String, resolution: ConnectionResolution) {
            listener?.onConnectionResult(endpointId, resolution.status.statusCode == ConnectionsStatusCodes.STATUS_OK)
        }

        override fun onDisconnected(endpointId: String) {
            sending.entries.filter { it.value.first == endpointId }.forEach { sending.remove(it.key)?.second?.complete(false) }
            listener?.onDisconnected(endpointId)
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
            listener?.onEndpointFound(endpointId, info.endpointName)
        }

        override fun onEndpointLost(endpointId: String) {
            listener?.onEndpointLost(endpointId)
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            // Only BYTES are part of the protocol; files and streams are ignored.
            if (payload.type == Payload.Type.BYTES) payload.asBytes()?.let { listener?.onPayload(endpointId, it) }
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) {
            when (update.status) {
                PayloadTransferUpdate.Status.SUCCESS -> sending.remove(update.payloadId)?.second?.complete(true)
                PayloadTransferUpdate.Status.FAILURE, PayloadTransferUpdate.Status.CANCELED ->
                    sending.remove(update.payloadId)?.second?.complete(false)
                else -> Unit
            }
        }
    }

    override fun bind(listener: NearbyListener) {
        this.listener = listener
    }

    override suspend fun startAdvertising(name: String) {
        val options = AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        call(ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING) { client.startAdvertising(name, serviceId, lifecycle, options) }
    }

    override suspend fun startDiscovery() {
        val options = DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build()
        call(ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) { client.startDiscovery(serviceId, discovery, options) }
    }

    override suspend fun requestConnection(name: String, endpointId: String) {
        call { client.requestConnection(name, endpointId, lifecycle) }
    }

    override suspend fun accept(endpointId: String) {
        call { client.acceptConnection(endpointId, payloads) }
    }

    override suspend fun reject(endpointId: String) {
        call { client.rejectConnection(endpointId) }
    }

    override suspend fun sendBytes(endpointId: String, bytes: ByteArray) {
        val payload = Payload.fromBytes(bytes)
        val outcome = CompletableDeferred<Boolean>()
        // Registered before the call: the update can arrive before the task of sendPayload completes.
        sending[payload.id] = endpointId to outcome
        try {
            call { client.sendPayload(endpointId, payload) }
            if (withTimeoutOrNull(sendTimeoutMs) { outcome.await() } != true) throw IOException("Payload not delivered")
        } finally {
            sending.remove(payload.id)
        }
    }

    override fun disconnect(endpointId: String) = client.disconnectFromEndpoint(endpointId)

    override fun stopAll() {
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        sending.values.forEach { it.second.complete(false) }
        sending.clear()
        listener = null
    }

    /** Runs [start] and waits for its task. A status in [tolerated] counts as success. */
    private suspend fun call(vararg tolerated: Int, start: () -> Task<Void>) {
        try {
            awaitTask(start())
        } catch (e: ApiException) {
            if (e.statusCode in tolerated) return
            throw IOException("Nearby: ${ConnectionsStatusCodes.getStatusCodeString(e.statusCode)}", e)
        }
    }

    private suspend fun awaitTask(task: Task<Void>) = suspendCancellableCoroutine { cont ->
        task.addOnSuccessListener { cont.resume(Unit) }
            .addOnFailureListener { cont.resumeWithException(it) }
            .addOnCanceledListener { cont.cancel() }
    }

    companion object {
        const val SERVICE_ID = "dev.pfongkye.ideas.household"
        const val SEND_TIMEOUT_MS = 30_000L
    }
}
