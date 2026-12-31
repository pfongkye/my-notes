package dev.pfongkye.ideas.sync.nearby

import android.content.Context
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

/** Whether Nearby Connections can work on this phone: it is part of Google Play services. */
fun interface PlayServicesCheck {
    fun isAvailable(): Boolean
}

class GmsPlayServicesCheck(private val context: Context) : PlayServicesCheck {
    override fun isAvailable(): Boolean =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
}
