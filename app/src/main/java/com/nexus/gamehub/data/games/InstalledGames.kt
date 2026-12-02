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

    fun listGames(): List<InstalledGame> = runCatching {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(intent, 0)
            .mapNotNull { resolve ->
                val app = resolve.applicationInfo ?: return@mapNotNull null
                val isGame = app.category == ApplicationInfo.CATEGORY_GAME
                if (!isGame) return@mapNotNull null
                val version = runCatching {
                    pm.getPackageInfo(app.packageName, 0).versionName
                }.getOrNull()
                InstalledGame(
                    packageName = app.packageName,
                    label = pm.getApplicationLabel(app).toString(),
                    versionName = version,
                    isGame = true,
                )
            }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())

    fun launch(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return runCatching {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
