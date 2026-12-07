package io.github.alexbarcelo.openmobilealerts.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import io.github.alexbarcelo.openmobilealerts.heartbeat.SyncTrigger
import java.util.concurrent.TimeUnit

/** Schedules [SyncWorker]: periodically, on connectivity changes and on demand. */
class SyncScheduler(private val context: Context) : SyncTrigger {
    private val workManager get() = WorkManager.getInstance(context)
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(WORK_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** One-off sync of every profile, or of one profile. */
    fun syncNow(profileId: String? = null, delaySeconds: Long = 0) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .apply { if (profileId != null) setInputData(workDataOf(SyncWorker.KEY_PROFILE_ID to profileId)) }
            .build()
        val name = if (profileId != null) "$WORK_ONCE:$profileId" else WORK_ONCE
        workManager.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    override fun syncProfile(profileId: String) = syncNow(profileId)

    /**
     * Registers the profile's current push endpoint with the bridge, starting or renewing its lease,
     * retrying with backoff.
     */
    override fun registerWithBridge(profileId: String) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BRIDGE_BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setInputData(
                workDataOf(SyncWorker.KEY_PROFILE_ID to profileId, SyncWorker.KEY_BRIDGE_ONLY to true),
            )
            .build()
        workManager.enqueueUniqueWork("$WORK_BRIDGE:$profileId", ExistingWorkPolicy.REPLACE, request)
    }

    /** Runs the bridge check of one profile if it is due, after [delaySeconds]. */
    override fun checkBridge(profileId: String, delaySeconds: Long) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            .setInputData(workDataOf(SyncWorker.KEY_PROFILE_ID to profileId, SyncWorker.KEY_CHECK to true))
            .build()
        workManager.enqueueUniqueWork("$WORK_CHECK:$profileId", ExistingWorkPolicy.REPLACE, request)
    }

    /** Triggers a sync whenever a new default network becomes available while the process is alive. */
    fun watchConnectivity() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    syncNow(delaySeconds = CONNECTIVITY_DEBOUNCE_SECONDS)
                }
            },
        )
    }

    companion object {
        const val PERIODIC_MINUTES = 15L
        const val CONNECTIVITY_DEBOUNCE_SECONDS = 5L
        const val BRIDGE_BACKOFF_SECONDS = 30L
        private const val WORK_PERIODIC = "sync-periodic"
        private const val WORK_ONCE = "sync-once"
        private const val WORK_BRIDGE = "bridge-register"
        private const val WORK_CHECK = "bridge-check"
    }
}
