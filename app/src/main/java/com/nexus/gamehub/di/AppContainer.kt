package com.nexus.gamehub.di

import android.app.Application
import com.nexus.gamehub.core.CoreRegistry
import com.nexus.gamehub.data.device.DeviceProfile
import com.nexus.gamehub.data.games.InstalledGames
import com.nexus.gamehub.data.perf.PerformanceMonitor
import com.nexus.gamehub.data.remote.RemoteIntegrations
import com.nexus.gamehub.data.repo.GameRepository
import com.nexus.gamehub.data.repo.SettingsRepository
import com.nexus.gamehub.data.db.NexusDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Lightweight manual DI container — keeps everything testable without a DI framework. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val database: NexusDatabase by lazy { NexusDatabase.create(app) }
    val settings: SettingsRepository by lazy { SettingsRepository(app, appScope) }
    val gameRepository: GameRepository by lazy {
        GameRepository(app, database.gameDao(), database.saveStateDao())
    }
    val deviceProfile: DeviceProfile by lazy { DeviceProfile.detect(app) }
    val performanceMonitor: PerformanceMonitor by lazy { PerformanceMonitor(app) }
    val installedGames: InstalledGames by lazy { InstalledGames(app) }
    val remoteIntegrations: RemoteIntegrations by lazy { RemoteIntegrations(app) }
    val coreRegistry: CoreRegistry = CoreRegistry
    val pcRuntimeInstaller: com.nexus.gamehub.data.pc.PcRuntimeInstaller by lazy {
        com.nexus.gamehub.data.pc.PcRuntimeInstaller(app)
    }
    val pcSessionLauncher: com.nexus.gamehub.data.pc.PcSessionLauncher by lazy {
        com.nexus.gamehub.data.pc.PcSessionLauncher(app)
    }
}
