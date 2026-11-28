package io.github.alexbarcelo.openmobilealerts.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.alexbarcelo.openmobilealerts.AppContainer
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.alerts.HeartbeatState

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as OmaApplication).container
        val engine = container.syncEngine
        val profileId = inputData.getString(KEY_PROFILE_ID)
        if (inputData.getBoolean(KEY_BRIDGE_ONLY, false) && profileId != null) {
            // The error is recorded in profile_state; give up after a few tries. The next sync, and
            // while contact is lost the heartbeat alarm, retry.
            val done = engine.registerWithBridge(profileId)
            if (done) reconcileIfLost(container, profileId)
            return if (done || runAttemptCount >= MAX_BRIDGE_ATTEMPTS) Result.success() else Result.retry()
        }
        if (profileId != null) engine.syncProfile(profileId) else engine.syncAll()
        // Failures are recorded per profile and retried by the next trigger.
        return Result.success()
    }

    /**
     * After registering again while contact is lost, alerts pushed meanwhile may be gone: reconcile
     * now rather than at the next periodic sync.
     */
    private suspend fun reconcileIfLost(container: AppContainer, profileId: String) {
        val profile = container.profiles.get(profileId) ?: return
        if (profile.hasAlertmanager && container.profiles.getState(profileId).heartbeatState == HeartbeatState.LOST) {
            container.syncScheduler.syncNow(profileId)
        }
    }

    companion object {
        const val KEY_PROFILE_ID = "profileId"
        const val KEY_BRIDGE_ONLY = "bridgeOnly"
        private const val MAX_BRIDGE_ATTEMPTS = 5
    }
}
