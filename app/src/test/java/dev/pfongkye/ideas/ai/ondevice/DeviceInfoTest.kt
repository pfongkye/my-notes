package dev.pfongkye.ideas.ai.ondevice

import java.util.Locale
import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceInfoTest {
    @Test
    fun formatsBytes() {
        assertEquals("0 B", DeviceInfo.formatBytes(0, Locale.ENGLISH))
        assertEquals("1023 B", DeviceInfo.formatBytes(1023, Locale.ENGLISH))
        assertEquals("1.0 KB", DeviceInfo.formatBytes(1024, Locale.ENGLISH))
        assertEquals("75.0 MB", DeviceInfo.formatBytes(75L * 1024 * 1024, Locale.ENGLISH))
        assertEquals("2.4 GB", DeviceInfo.formatBytes(2_588_147_712, Locale.ENGLISH))
        assertEquals("3.4 GB", DeviceInfo.formatBytes(3_655_827_456, Locale.ENGLISH))
    }

    @Test
    fun formatsBytesInFrench() {
        val fr = Locale.FRENCH
        assertEquals("0 o", DeviceInfo.formatBytes(0, fr))
        assertEquals("1023 o", DeviceInfo.formatBytes(1023, fr))
        assertEquals("1,0 Ko", DeviceInfo.formatBytes(1024, fr))
        assertEquals("75,0 Mo", DeviceInfo.formatBytes(75L * 1024 * 1024, fr))
        assertEquals("2,4 Go", DeviceInfo.formatBytes(2_588_147_712, fr))
        assertEquals("2.4 GB", DeviceInfo.formatBytes(2_588_147_712, Locale.US))
    }

    @Test
    fun mapsThermalStatus() {
        assertEquals(ThermalLevel.NONE, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_NONE))
        assertEquals(ThermalLevel.LIGHT, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_LIGHT))
        assertEquals(ThermalLevel.MODERATE, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_MODERATE))
        assertEquals(ThermalLevel.SEVERE, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_SEVERE))
        assertEquals(ThermalLevel.CRITICAL, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_CRITICAL))
        assertEquals(ThermalLevel.CRITICAL, DeviceInfo.thermalLevel(PowerManager.THERMAL_STATUS_SHUTDOWN))
    }

    @Test
    fun ramHintAllowsTenPercentSlack() {
        val gib = DeviceInfo.GIB
        assertFalse(DeviceInfo.lacksRam(8 * gib, 8))
        assertFalse(DeviceInfo.lacksRam((7.4 * gib).toLong(), 8)) // an "8 GB" phone reports about 7.4 GiB
        assertTrue(DeviceInfo.lacksRam(6 * gib, 8))
        assertFalse(DeviceInfo.lacksRam(1, null))
    }
}
