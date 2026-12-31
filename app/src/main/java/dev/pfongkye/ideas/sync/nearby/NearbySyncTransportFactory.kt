package dev.pfongkye.ideas.sync.nearby

import android.content.Context
import dev.pfongkye.ideas.sync.SyncTransport
import dev.pfongkye.ideas.sync.SyncTransportFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Builds a fresh [NearbyTransport] on a new Nearby client for each sync window. */
class NearbySyncTransportFactory(private val context: Context) : SyncTransportFactory {
    override fun create(tag: String, deviceId: String): SyncTransport =
        NearbyTransport(GmsNearbyClient(context), tag, deviceId, CoroutineScope(SupervisorJob() + Dispatchers.Default))
}
