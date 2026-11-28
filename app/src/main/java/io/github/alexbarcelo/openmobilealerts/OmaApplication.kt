package io.github.alexbarcelo.openmobilealerts

import android.app.Application

class OmaApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannels()
        container.syncScheduler.schedulePeriodic()
        container.syncScheduler.watchConnectivity()
    }
}
