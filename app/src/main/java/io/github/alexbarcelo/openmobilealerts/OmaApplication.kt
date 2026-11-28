package io.github.alexbarcelo.openmobilealerts

import android.app.Application
import kotlinx.coroutines.launch

class OmaApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.notifier.createChannels()
        container.syncScheduler.schedulePeriodic()
        container.syncScheduler.watchConnectivity()
        // The process may have been dead for longer than the bridge lease, or across a bridge restart.
        container.appScope.launch { container.registerAllWithBridge() }
    }
}
