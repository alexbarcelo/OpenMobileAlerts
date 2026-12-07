package io.github.alexbarcelo.openmobilealerts.sync

import io.github.alexbarcelo.openmobilealerts.alerts.AlertRepository
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.RemoteAlert
import io.github.alexbarcelo.openmobilealerts.api.AlertmanagerClient
import io.github.alexbarcelo.openmobilealerts.connection.ConnectionResolver
import io.github.alexbarcelo.openmobilealerts.connection.Target
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeCallResult
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeCheckMonitor
import io.github.alexbarcelo.openmobilealerts.push.RegistrationManager
import io.github.alexbarcelo.openmobilealerts.settings.SettingsRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.time.Duration
import java.time.Instant

data class SyncOutcome(val profileId: String, val reconciled: Boolean, val error: String?)

/**
 * The pull path: reconciles alerts with Alertmanager and refreshes push/bridge registration.
 * Used by [SyncWorker] and directly by the UI (pull-to-refresh).
 */
class SyncEngine(
    private val profiles: ProfileRepository,
    private val alerts: AlertRepository,
    private val alertmanager: AlertmanagerClient,
    private val resolver: ConnectionResolver,
    private val registration: RegistrationManager,
    private val checks: BridgeCheckMonitor,
    private val settings: SettingsRepository,
) {
    private val mutex = Mutex()

    suspend fun syncAll(): List<SyncOutcome> = mutex.withLock {
        val outcomes = profiles.getAll().map { syncLocked(it) }
        val retention = settings.current().historyRetentionDays
        alerts.pruneResolved(Instant.now().minus(Duration.ofDays(retention.toLong())))
        outcomes
    }

    suspend fun syncProfile(profileId: String): SyncOutcome? = mutex.withLock {
        profiles.get(profileId)?.let { syncLocked(it) }
    }

    /**
     * Registers the current push endpoint with the bridge. Returns false only for a failure worth
     * retrying soon (bridge unreachable).
     */
    suspend fun registerWithBridge(profileId: String): Boolean = mutex.withLock {
        val profile = profiles.get(profileId)?.takeIf { it.hasBridge } ?: return@withLock true
        registration.registerWithBridge(profile) !is BridgeCallResult.Unreachable
    }

    /** Runs the bridge check of a profile if it is due (see [BridgeCheckMonitor]). */
    suspend fun checkIfDue(profileId: String): Boolean = mutex.withLock {
        val profile = profiles.get(profileId)?.takeIf { it.hasBridge } ?: return@withLock false
        registration.ensurePushRegistration(profile)
        checks.checkIfDue(profileId)
    }

    /** Runs the bridge check of a profile now ("Check now"). */
    suspend fun checkNow(profileId: String) = mutex.withLock {
        val profile = profiles.get(profileId)?.takeIf { it.hasBridge } ?: return@withLock
        registration.ensurePushRegistration(profile)
        checks.checkNow(profileId)
    }

    private suspend fun syncLocked(profile: ProfileEntity): SyncOutcome {
        var error: String? = null
        var reconciled = false

        if (profile.hasAlertmanager) {
            try {
                reconcile(profile)
                reconciled = true
            } catch (e: IOException) {
                error = e.message ?: e.javaClass.simpleName
            }
        }

        if (profile.hasBridge) {
            registration.ensurePushRegistration(profile)
            // A due check registers by itself. Otherwise renew on every sync, even when
            // isBridgeRegistered: the bridge keeps registrations as in-memory leases and forgets them
            // on restart (protocol §4.3.1), so this bounds the gap after a bridge restart to the sync
            // period. Debounced, so bursts of syncs send one request.
            if (!checks.checkIfDue(profile.id)) registration.registerOnSync(profile)
        }

        profiles.updateState(profile.id) {
            it.copy(
                lastSyncAt = if (reconciled) System.currentTimeMillis() else it.lastSyncAt,
                lastSyncError = error,
            )
        }
        return SyncOutcome(profile.id, reconciled, error)
    }

    private suspend fun reconcile(profile: ProfileEntity) {
        val auth = AlertmanagerClient.authFor(profile)
        val queriedAt = Instant.now()
        val remote = resolver.withBaseUrl(profile, Target.ALERTMANAGER) { alertmanager.activeAlerts(it, auth) }
        val heartbeatFps = profiles.getState(profile.id).heartbeatFingerprintSet
        alerts.reconcile(profile.id, remote.filterNot { isHeartbeat(it, heartbeatFps) }, queriedAt)
    }

    /** Heartbeat alerts are handled by the heartbeat monitor and never listed as alerts. */
    private fun isHeartbeat(alert: RemoteAlert, heartbeatFps: Set<String>): Boolean =
        alert.fingerprint in heartbeatFps ||
            (heartbeatFps.isEmpty() && alert.name == DEFAULT_HEARTBEAT_ALERTNAME)

    companion object {
        /** Conventional heartbeat alert name, used until the first heartbeat reveals the real ones. */
        const val DEFAULT_HEARTBEAT_ALERTNAME = "Watchdog"
    }
}
