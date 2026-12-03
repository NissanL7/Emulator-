package com.nexus.gamehub

import android.app.Application
import com.nexus.gamehub.di.AppContainer

class NexusApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
