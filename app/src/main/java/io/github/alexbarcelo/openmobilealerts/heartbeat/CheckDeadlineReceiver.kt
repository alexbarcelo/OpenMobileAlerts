package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.util.goAsync

/** Fires when a requested heartbeat should have arrived. */
class CheckDeadlineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CHECK_DEADLINE) return
        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID) ?: return
        val container = (context.applicationContext as OmaApplication).container
        goAsync { container.checkMonitor.onDeadline(profileId) }
    }

    companion object {
        const val ACTION_CHECK_DEADLINE = "io.github.alexbarcelo.openmobilealerts.CHECK_DEADLINE"
        const val EXTRA_PROFILE_ID = "profileId"
    }
}
