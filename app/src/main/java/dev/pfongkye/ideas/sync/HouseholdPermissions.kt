package dev.pfongkye.ideas.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * The runtime permissions Nearby Connections needs on Android 14 and later. Location is not among them: the Bluetooth
 * scan and Wi-Fi permissions are declared `neverForLocation`. The other permissions of the manifest are normal ones,
 * granted at install.
 */
object HouseholdPermissions {
    val REQUIRED: List<String> = listOf(
        Manifest.permission.BLUETOOTH_ADVERTISE,
        Manifest.permission.BLUETOOTH_CONNECT,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.NEARBY_WIFI_DEVICES,
    )

    /** The permissions of [REQUIRED] that [isGranted] denies, in order. */
    fun missing(isGranted: (String) -> Boolean): List<String> = REQUIRED.filterNot(isGranted)

    fun missing(context: Context): List<String> =
        missing { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

/** What the controller asks before it starts the radio. */
fun interface PermissionCheck {
    /** The runtime permissions still to be granted; empty when the radio may start. */
    fun missing(): List<String>
}
