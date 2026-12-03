package com.nexus.gamehub.data.games

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo

data class InstalledGame(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val isGame: Boolean,
)

/**
 * Discovers installed Android games via launcher-intent queries (no QUERY_ALL_PACKAGES) and
 * launches them through the platform's own mechanism. Nexus does not "emulate" Android apps —
 * it is a unified launcher.
 */
class InstalledGames(private val context: Context) {

    fun listGames(): List<InstalledGame> {
        return runCatching {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolves = pm.queryIntentActivities(intent, 0)
            val games = mutableListOf<InstalledGame>()
            for (resolve in resolves) {
                val pkg = resolve.activityInfo?.packageName ?: continue
                // ApplicationInfo lookup by package (ResolveInfo.applicationInfo is not on the
                // public API surface; the category flag lives on ApplicationInfo).
                val app = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: continue
                if (app.category != ApplicationInfo.CATEGORY_GAME) continue
                val label = runCatching { resolve.loadLabel(pm).toString() }.getOrDefault(pkg)
                val version = runCatching {
                    pm.getPackageInfo(pkg, 0).versionName
                }.getOrNull()
                games += InstalledGame(
                    packageName = pkg,
                    label = label,
                    versionName = version,
                    isGame = true,
                )
            }
            games.sortedBy { it.label.lowercase() }
        }.getOrDefault(emptyList())
    }

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
