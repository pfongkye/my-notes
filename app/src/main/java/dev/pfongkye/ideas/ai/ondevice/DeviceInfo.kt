package dev.pfongkye.ideas.ai.ondevice

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import java.io.File
import java.util.Locale

/** What the device reports. A small interface so benchmark and RAM checks run on the JVM. */
interface DeviceProbe {
    val totalRamBytes: Long
    val availableRamBytes: Long

    /** One of the `PowerManager.THERMAL_STATUS_*` values. */
    val thermalStatus: Int

    /** Bytes the native heap has allocated (model weights mapped by native code can show here). */
    val nativeHeapBytes: Long

    /** Proportional set size of this process in bytes. */
    val processPssBytes: Long

    fun freeStorageBytes(path: File): Long
}

class AndroidDeviceProbe(context: Context) : DeviceProbe {
    private val appContext = context.applicationContext
    private val activityManager = appContext.getSystemService(ActivityManager::class.java)
    private val powerManager = appContext.getSystemService(PowerManager::class.java)

    private fun memoryInfo() = ActivityManager.MemoryInfo().also { activityManager.getMemoryInfo(it) }

    override val totalRamBytes: Long get() = memoryInfo().totalMem
    override val availableRamBytes: Long get() = memoryInfo().availMem
    override val thermalStatus: Int get() = powerManager.currentThermalStatus
    override val nativeHeapBytes: Long get() = Debug.getNativeHeapAllocatedSize()
    override val processPssBytes: Long get() = Debug.getPss() * 1024L

    override fun freeStorageBytes(path: File): Long {
        var dir: File? = path
        while (dir != null && !dir.exists()) dir = dir.parentFile
        return StatFs((dir ?: path).path).availableBytes
    }
}

enum class ThermalLevel { NONE, LIGHT, MODERATE, SEVERE, CRITICAL }

object DeviceInfo {
    const val GIB = 1024L * 1024L * 1024L

    fun thermalLevel(status: Int): ThermalLevel = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> ThermalLevel.NONE
        PowerManager.THERMAL_STATUS_LIGHT -> ThermalLevel.LIGHT
        PowerManager.THERMAL_STATUS_MODERATE -> ThermalLevel.MODERATE
        PowerManager.THERMAL_STATUS_SEVERE -> ThermalLevel.SEVERE
        else -> if (status > PowerManager.THERMAL_STATUS_SEVERE) ThermalLevel.CRITICAL else ThermalLevel.NONE
    }

    /**
     * Binary units with one decimal, for example `2.4 GB` or `75.0 MB`. French uses its own unit
     * symbols and decimal comma (`2,4 Go`, `75,0 Mo`, `3 o`).
     */
    fun formatBytes(bytes: Long, locale: Locale = Locale.getDefault()): String {
        val french = locale.language == "fr"
        val byteUnit = if (french) "o" else "B"
        if (bytes < 1024) return "$bytes $byteUnit"
        val units = if (french) listOf("Ko", "Mo", "Go", "To") else listOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = -1
        while (value >= 1024 && unit < units.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(if (french) Locale.FRANCE else Locale.ROOT, "%.1f %s", value, units[unit])
    }

    /** True when the device has clearly less memory than the model's hint. Marketed RAM sizes read lower than nominal, so 10% slack. */
    fun lacksRam(totalRamBytes: Long, minRamGb: Int?): Boolean =
        minRamGb != null && totalRamBytes < (minRamGb * GIB * 0.9).toLong()
}
