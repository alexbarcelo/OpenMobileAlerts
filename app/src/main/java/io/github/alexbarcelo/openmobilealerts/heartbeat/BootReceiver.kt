package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.util.goAsync

/**
 * Restores check deadlines (alarms are lost on reboot and on app update), problem notifications and
 * the periodic sync, and renews the bridge registrations.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val container = (context.applicationContext as OmaApplication).container
        goAsync {
            container.checkMonitor.restoreAll()
            container.syncScheduler.schedulePeriodic()
            container.registerAllWithBridge()
        }
    }
}
