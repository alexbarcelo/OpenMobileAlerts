package io.github.alexbarcelo.openmobilealerts.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import io.github.alexbarcelo.openmobilealerts.OmaApplication

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val engine = (applicationContext as OmaApplication).container.syncEngine
        val profileId = inputData.getString(KEY_PROFILE_ID)
        if (inputData.getBoolean(KEY_BRIDGE_ONLY, false) && profileId != null) {
            // The error is recorded in profile_state; give up after a few tries. The next sync and
            // the next bridge check retry.
            val done = engine.registerWithBridge(profileId)
            return if (done || runAttemptCount >= MAX_BRIDGE_ATTEMPTS) Result.success() else Result.retry()
        }
        if (inputData.getBoolean(KEY_CHECK, false) && profileId != null) {
            // Retries are scheduled by the check monitor itself (nextCheckAt).
            engine.checkIfDue(profileId)
            return Result.success()
        }
        if (profileId != null) engine.syncProfile(profileId) else engine.syncAll()
        // Failures are recorded per profile and retried by the next trigger.
        return Result.success()
    }

    companion object {
        const val KEY_PROFILE_ID = "profileId"
        const val KEY_BRIDGE_ONLY = "bridgeOnly"
        const val KEY_CHECK = "check"
        private const val MAX_BRIDGE_ATTEMPTS = 5
    }
}
