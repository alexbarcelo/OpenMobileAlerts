package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.util.goAsync

class HeartbeatAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_HEARTBEAT_DEADLINE) return
        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID) ?: return
        val container = (context.applicationContext as OmaApplication).container
        goAsync { container.heartbeatMonitor.onAlarm(profileId) }
    }

    companion object {
        const val ACTION_HEARTBEAT_DEADLINE = "io.github.alexbarcelo.openmobilealerts.HEARTBEAT_DEADLINE"
        const val EXTRA_PROFILE_ID = "profileId"
    }
}
