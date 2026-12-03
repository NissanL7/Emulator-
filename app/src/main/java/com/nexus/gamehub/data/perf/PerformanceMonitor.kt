package com.nexus.gamehub.data.perf

import android.app.ActivityManager
import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

data class PerfSample(
    val cpuPercent: Float?,
    val perCore: List<Float>,
    val memAvailMb: Long,
    val memTotalMb: Long,
    val memLow: Boolean,
    val appPssMb: Float?,
    val batteryPercent: Int?,
    val batteryTempC: Float?,
    val batteryCurrentMa: Int?,
    val thermalStatus: Int?,
    val storageFreeMb: Long,
    val storageTotalMb: Long,
    val uptimeMs: Long,
)

/** FPS / active-session data published by the emulator screen — real values only. */
object LiveMetrics {
    private val _sessionFps = MutableStateFlow<Float?>(null)
    val sessionFps: StateFlow<Float?> = _sessionFps

    private val _sessionGame = MutableStateFlow<String?>(null)
    val sessionGame: StateFlow<String?> = _sessionGame

    fun publish(gameTitle: String?, fps: Float?) {
        _sessionFps.value = fps
        if (gameTitle != null) _sessionGame.value = gameTitle
    }

    fun clearSession() {
        _sessionFps.value = null
    }
}

/**
 * Real device metrics only. CPU load comes from /proc/stat deltas; memory from ActivityManager;
 * battery from BatteryManager properties (null when the device does not expose them); thermal
 * status from PowerManager (API 29+); storage from StatFs. No synthetic numbers anywhere.
 */
class PerformanceMonitor(private val context: Context) {

    private data class CpuTimes(val total: Long, val idle: Long)

    private val powerManager: PowerManager? = context.getSystemService(PowerManager::class.java)

    val thermalNames = listOf("OK", "Light", "Moderate", "Severe", "Critical", "Emergency", "Shutdown")

    private fun readCpuTimes(): List<CpuTimes> {
        val out = mutableListOf<CpuTimes>()
        runCatching {
            java.io.File("/proc/stat").bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!line.startsWith("cpu")) break
                    val values = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
                    if (values.size >= 4) {
                        val idle = values[3] + values.getOrElse(4) { 0L }
                        out += CpuTimes(values.sum(), idle)
                    }
                }
            }
        }
        return out
    }

    suspend fun sample(windowMs: Long = 350): PerfSample {
        val first = readCpuTimes()
        delay(windowMs)
        val second = readCpuTimes()

        var overall: Float? = null
        val perCore = mutableListOf<Float>()
        if (first.size == second.size && first.size > 1) {
            for (i in 1 until first.size) {
                val dt = second[i].total - first[i].total
                val di = second[i].idle - first[i].idle
                perCore += if (dt > 0) ((dt - di).toFloat() / dt * 100f).coerceIn(0f, 100f) else 0f
            }
            val dt = second[0].total - first[0].total
            val di = second[0].idle - first[0].idle
            if (dt > 0) overall = ((dt - di).toFloat() / dt * 100f).coerceIn(0f, 100f)
        }

        val am = context.getSystemService(ActivityManager::class.java)
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val dm = Debug.MemoryInfo()
        Debug.getMemoryInfo(dm)

        val bm = context.getSystemService(BatteryManager::class.java)
        val capacity = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        // Battery temperature is not exposed by the public BatteryManager API surface;
        // read the standard sysfs node instead (null when the kernel does not provide it).
        val tempRaw = runCatching {
            java.io.File("/sys/class/power_supply/battery/temp").readText().trim().toFloatOrNull()
        }.getOrNull()
        val current = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)

        val stat = runCatching { StatFs(context.filesDir.path) }.getOrNull()

        return PerfSample(
            cpuPercent = overall,
            perCore = perCore,
            memAvailMb = mem.availMem / (1024 * 1024),
            memTotalMb = mem.totalMem / (1024 * 1024),
            memLow = mem.lowMemory,
            appPssMb = if (dm.totalPss > 0) dm.totalPss / 1024f else null,
            batteryPercent = if (capacity in 1..100) capacity else null,
            batteryTempC = tempRaw?.div(10f),
            batteryCurrentMa = if (current != Int.MIN_VALUE && current != 0) current / 1000 else null,
            thermalStatus = if (Build.VERSION.SDK_INT >= 29) powerManager?.currentThermalStatus else null,
            storageFreeMb = stat?.availableBytes?.div(1024 * 1024) ?: 0,
            storageTotalMb = stat?.totalBytes?.div(1024 * 1024) ?: 0,
            uptimeMs = System.currentTimeMillis() - android.os.SystemClock.elapsedRealtime(),
        )
    }

    /**
     * Continuous observation. Consumed only while a screen is actively showing it
     * (collectAsState cancels on leave) — no background service, no battery drain.
     */
    fun observe(): Flow<PerfSample> = flow {
        while (true) {
            emit(sample(500))
        }
    }.flowOn(Dispatchers.Default)
}
