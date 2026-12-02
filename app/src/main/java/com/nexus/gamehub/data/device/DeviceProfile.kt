package com.nexus.gamehub.data.device

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.WindowManager

enum class Tier { LOW, MID, HIGH }

data class DeviceProfile(
    val model: String,
    val manufacturer: String,
    val androidVersion: Int,
    val abi: String,
    val cores: Int,
    val totalRamMb: Long,
    val isLowRam: Boolean,
    val vulkan: Boolean,
    val screenWidth: Int,
    val screenHeight: Int,
    val densityDpi: Int,
    val refreshHz: Float,
    val freeStorageMb: Long,
    val tier: Tier,
) {
    val tierLabel: String get() = when (tier) {
        Tier.LOW -> "Low-end profile"
        Tier.MID -> "Mid-range profile"
        Tier.HIGH -> "High-end profile"
    }

    companion object {
        fun detect(context: Context): DeviceProfile {
            val am = context.getSystemService(ActivityManager::class.java)
            val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val totalMb = mem.totalMem / (1024 * 1024)

            @Suppress("DEPRECATION")
            val wm = context.getSystemService(WindowManager::class.java)
            val metrics = DisplayMetrics()
            runCatching { wm.defaultDisplay.getRealMetrics(metrics) }

            val freeMb = runCatching {
                val stat = StatFs(context.filesDir.path)
                stat.availableBytes / (1024 * 1024)
            }.getOrDefault(0L)

            val vulkan = Build.VERSION.SDK_INT >= 24 &&
                runCatching {
                    context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION)
                }.getOrDefault(false)

            val tier = when {
                mem.isLowMemory || totalMb < 2048 || Build.VERSION.SDK_INT < 26 -> Tier.LOW
                totalMb >= 6144 && Runtime.getRuntime().availableProcessors() >= 8 && Build.VERSION.SDK_INT >= 31 -> Tier.HIGH
                totalMb >= 3072 && Runtime.getRuntime().availableProcessors() >= 6 -> Tier.MID
                else -> Tier.LOW
            }

            return DeviceProfile(
                model = Build.MODEL ?: "unknown",
                manufacturer = Build.MANUFACTURER ?: "unknown",
                androidVersion = Build.VERSION.SDK_INT,
                abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
                cores = Runtime.getRuntime().availableProcessors(),
                totalRamMb = totalMb,
                isLowRam = mem.isLowMemory,
                vulkan = vulkan,
                screenWidth = metrics.widthPixels,
                screenHeight = metrics.heightPixels,
                densityDpi = metrics.densityDpi,
                refreshHz = metrics.refreshRate,
                freeStorageMb = freeMb,
                tier = tier,
            )
        }
    }
}
