package dev.pfongkye.ideas.sync

import android.Manifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HouseholdPermissionsTest {
    @Test
    fun noneGrantedMeansAllMissing() {
        assertEquals(HouseholdPermissions.REQUIRED, HouseholdPermissions.missing { false })
    }

    @Test
    fun allGrantedMeansNoneMissing() {
        assertTrue(HouseholdPermissions.missing { true }.isEmpty())
    }

    @Test
    fun onlyTheDeniedOnesAreListed() {
        val missing = HouseholdPermissions.missing { it != Manifest.permission.BLUETOOTH_SCAN && it != Manifest.permission.NEARBY_WIFI_DEVICES }
        assertEquals(listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES), missing)
    }

    @Test
    fun locationIsNeverAsked() {
        assertFalse(HouseholdPermissions.REQUIRED.any { it.contains("LOCATION") })
    }

    @Test
    fun everyRequiredPermissionIsInTheManifest() {
        val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).first { it.exists() }.readText()
        for (permission in HouseholdPermissions.REQUIRED) assertTrue(permission, manifest.contains("\"$permission\""))
    }

    @Test
    fun scanAndWifiAreDeclaredNeverForLocation() {
        val manifest = listOf("src/main/AndroidManifest.xml", "app/src/main/AndroidManifest.xml").map(::File).first { it.exists() }.readText()
        for (name in listOf("BLUETOOTH_SCAN", "NEARBY_WIFI_DEVICES")) {
            val tag = Regex("""<uses-permission[^>]*android\.permission\.$name"[^>]*>""", RegexOption.DOT_MATCHES_ALL).find(manifest)!!.value
            assertTrue(name, tag.contains("neverForLocation"))
        }
    }
}
