package com.nexus.gamehub.data.remote

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

data class RemoteApp(
    val id: String,
    val name: String,
    val packageName: String,
    val installUrl: String,
    val description: String,
    val requiresHost: String,
)

/**
 * Remote gaming via OFFICIAL clients. Nexus launches these apps and provides real network
 * diagnostics; it does not re-implement proprietary streaming protocols or bypass anything.
 */
class RemoteIntegrations(private val context: Context) {

    val apps: List<RemoteApp> = listOf(
        RemoteApp(
            "moonlight", "Moonlight", "com.limelight",
            "https://moonlight-stream.org",
            "Open-source client for NVIDIA GameStream and the Sunshine host (GPLv3). Streams your own PC's games at up to 120 FPS.",
            "PC running Sunshine or GeForce Experience",
        ),
        RemoteApp(
            "steamlink", "Steam Link", "com.valvesoftware.steamlink",
            "https://play.google.com/store/apps/details?id=com.valvesoftware.steamlink",
            "Valve's official client. Streams your existing Steam library from a PC on the same network.",
            "PC running Steam",
        ),
        RemoteApp(
            "xbox", "Xbox", "com.microsoft.xboxone.smartglass",
            "https://play.google.com/store/apps/details?id=com.microsoft.xboxone.smartglass",
            "Microsoft's official app for Xbox remote play and cloud gaming (where available).",
            "Xbox console or Game Pass Ultimate",
        ),
        RemoteApp(
            "gfn", "GeForce NOW", "com.nvidia.geforce.now",
            "https://play.google.com/store/apps/details?id=com.nvidia.geforce.now",
            "NVIDIA's official cloud-streaming client for supported titles.",
            "GeForce NOW account",
        ),
    )

    fun isInstalled(packageName: String): Boolean = runCatching {
        context.packageManager.getLaunchIntentForPackage(packageName) != null
    }.getOrDefault(false)

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openUrl(url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    }.getOrDefault(false)

    /** Real TCP connect latency in ms, or null when the host is unreachable. */
    suspend fun tcpLatencyMs(host: String, port: Int, timeoutMs: Int = 2500): Long? = withContext(Dispatchers.IO) {
        if (host.isBlank() || port !in 1..65535) return@withContext null
        val start = System.nanoTime()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
            }
            (System.nanoTime() - start) / 1_000_000
        } catch (_: Exception) {
            null
        }
    }

    /** OS-reported link bandwidth estimate for the active network (may be null). */
    fun downstreamKbps(): Long? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.linkDownstreamBandwidthKbps
    }.getOrNull()

    fun isMetered(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.isActiveNetworkMetered
    }.getOrDefault(false)
}
