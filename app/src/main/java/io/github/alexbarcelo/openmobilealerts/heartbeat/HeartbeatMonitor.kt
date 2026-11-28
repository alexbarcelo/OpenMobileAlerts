package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.alerts.HeartbeatState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.notify.NotificationIds
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import io.github.alexbarcelo.openmobilealerts.protocol.OmaWatchdog
import io.github.alexbarcelo.openmobilealerts.protocol.WatchdogStatus
import java.time.Clock

/** Posts and clears the per-profile pipeline alarm notification. Implemented by `AlertNotifier`. */
interface PipelineNotifier {
    fun showHeartbeatLost(profileId: String, profileName: String, problem: PipelineProblem)

    fun clearHeartbeatLost(profileId: String)
}

/** Background work the heartbeat monitor triggers. Implemented by `SyncScheduler`. */
interface SyncTrigger {
    /** Registers the profile with the bridge again (new lease), retrying with backoff. */
    fun registerWithBridge(profileId: String)

    /** Full sync of one profile, including reconciliation with Alertmanager. */
    fun syncProfile(profileId: String)
}

/** One wake-up alarm per profile. */
interface HeartbeatAlarms {
    fun schedule(profileId: String, triggerAtMillis: Long)

    fun cancel(profileId: String)
}

/** [HeartbeatAlarms] on `AlarmManager.setAndAllowWhileIdle`, delivered to [HeartbeatAlarmReceiver]. */
class AndroidHeartbeatAlarms(private val context: Context) : HeartbeatAlarms {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override fun schedule(profileId: String, triggerAtMillis: Long) {
        // Inexact but Doze-proof; a few minutes of slack is fine for a dead man's switch.
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent(profileId))
    }

    override fun cancel(profileId: String) {
        alarmManager.cancel(pendingIntent(profileId))
    }

    private fun pendingIntent(profileId: String): PendingIntent {
        val intent = Intent(context, HeartbeatAlarmReceiver::class.java)
            .setAction(HeartbeatAlarmReceiver.ACTION_HEARTBEAT_DEADLINE)
            .putExtra(HeartbeatAlarmReceiver.EXTRA_PROFILE_ID, profileId)
        return PendingIntent.getBroadcast(
            context,
            NotificationIds.heartbeat(profileId),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/**
 * Dead man's switch on the bridge's heartbeat pings, plus the Watchdog state they carry.
 *
 * Every heartbeat pushes the "lost contact" alarm to `now + interval × grace`. The Watchdog section
 * of each heartbeat says whether Prometheus → Alertmanager → bridge still works; see
 * [HeartbeatPolicy.watchdogState]. One persistent notification per profile reports the worst
 * problem: lost contact, then Prometheus not reporting, then Alertmanager silent.
 *
 * The bridge keeps registrations in memory only (protocol §4.3.1), so losing contact may mean it
 * restarted and forgot this device. While contact is lost, the alarm keeps firing every heartbeat
 * interval and each time registers with the bridge again; the bridge answers a new registration
 * with a heartbeat, which ends the retries. Heartbeats also renew the lease once half of it passed.
 */
class HeartbeatMonitor(
    private val profiles: ProfileRepository,
    private val notifier: PipelineNotifier,
    private val sync: SyncTrigger,
    private val alarms: HeartbeatAlarms,
    private val clock: Clock = Clock.systemUTC(),
) {
    suspend fun onHeartbeat(profileId: String, message: OmaMessage) {
        require(message.type == OmaType.HEARTBEAT) { "not a heartbeat message: ${message.type}" }
        val profile = profiles.get(profileId) ?: return
        val sent = message.sent.toEpochMilli()
        val now = clock.millis()
        val wd = message.watchdog
        var applied = false
        var wasLost = false
        val state = profiles.updateState(profileId) { current ->
            val last = current.lastHeartbeatSent
            if (last != null && sent <= last) return@updateState current
            applied = true
            wasLost = current.heartbeatState == HeartbeatState.LOST
            val fps = (current.heartbeatFingerprintSet + wd?.fingerprints.orEmpty()).joinToString(",")
            current.copy(
                heartbeatState = HeartbeatState.OK,
                lastHeartbeatAt = now,
                lastHeartbeatSent = sent,
                heartbeatIntervalSeconds = message.heartbeatIntervalSeconds,
                heartbeatFingerprints = fps,
                watchdogState = HeartbeatPolicy.watchdogState(wd, profile.heartbeatGrace),
                lastWatchdogAt = wd?.ageSeconds?.let { now - it * 1000L } ?: current.lastWatchdogAt,
            )
        } ?: return

        // Heartbeats wake the app through the distributor even when WorkManager is deferred, so
        // this is where the lease is renewed in time.
        if (profile.hasBridge && BridgeLeasePolicy.needsRenewal(state.bridgeRegisteredAt, state.bridgeLeaseExpiresAt, now)) {
            sync.registerWithBridge(profileId)
        }
        if (!applied) return

        HeartbeatPolicy.deadline(now, state.heartbeatIntervalSeconds, profile.heartbeatGrace)
            ?.let { alarms.schedule(profileId, it) }
        showOrClear(profileId, profile.name, HeartbeatPolicy.problem(state.heartbeatState, state.watchdogState))
        // Pushes sent while contact was lost may be gone (e.g. the bridge forgot this device):
        // reconcile now instead of waiting for the periodic sync.
        if (wasLost && profile.hasAlertmanager) sync.syncProfile(profileId)
    }

    private fun showOrClear(profileId: String, profileName: String, problem: PipelineProblem?) {
        if (problem == null) {
            notifier.clearHeartbeatLost(profileId)
        } else {
            notifier.showHeartbeatLost(profileId, profileName, problem)
        }
    }

    /**
     * Called when the alarm fires. Raises the alarm unless a heartbeat arrived meanwhile, and while
     * contact stays lost, registers with the bridge again.
     */
    suspend fun onAlarm(profileId: String) {
        val profile = profiles.get(profileId) ?: return
        val current = profiles.getState(profileId)
        when (current.heartbeatState) {
            HeartbeatState.WAITING -> return
            HeartbeatState.LOST -> {
                retryRegistration(profile, current.heartbeatIntervalSeconds)
                return
            }
            HeartbeatState.OK -> Unit
        }
        val deadline = HeartbeatPolicy.deadline(
            current.lastHeartbeatAt,
            current.heartbeatIntervalSeconds,
            profile.heartbeatGrace,
        ) ?: return
        if (deadline > clock.millis()) {
            alarms.schedule(profileId, deadline)
            return
        }
        profiles.updateState(profileId) {
            if (it.heartbeatState == HeartbeatState.OK && it.lastHeartbeatAt == current.lastHeartbeatAt) {
                it.copy(heartbeatState = HeartbeatState.LOST)
            } else {
                it
            }
        }
        if (profiles.getState(profileId).heartbeatState == HeartbeatState.LOST) {
            notifier.showHeartbeatLost(profileId, profile.name, PipelineProblem.LOST_CONTACT)
            retryRegistration(profile, current.heartbeatIntervalSeconds)
        }
    }

    /** Registers with the bridge again (it may have restarted) and re-arms the alarm for the next try. */
    private fun retryRegistration(profile: ProfileEntity, intervalSeconds: Long?) {
        if (!profile.hasBridge) return
        sync.registerWithBridge(profile.id)
        alarms.schedule(profile.id, HeartbeatPolicy.lostRetryAt(clock.millis(), intervalSeconds))
    }

    /** Re-arms alarms after boot or app update, and re-posts alarms that were already raised. */
    suspend fun restoreAll() {
        for ((profile, state) in profiles.getAllWithState()) {
            when (state.heartbeatState) {
                HeartbeatState.OK ->
                    HeartbeatPolicy.deadline(state.lastHeartbeatAt, state.heartbeatIntervalSeconds, profile.heartbeatGrace)
                        ?.let { alarms.schedule(profile.id, it) }
                HeartbeatState.LOST -> if (profile.hasBridge) {
                    alarms.schedule(profile.id, HeartbeatPolicy.lostRetryAt(clock.millis(), state.heartbeatIntervalSeconds))
                }
                HeartbeatState.WAITING -> Unit
            }
            HeartbeatPolicy.problem(state.heartbeatState, state.watchdogState)
                ?.let { notifier.showHeartbeatLost(profile.id, profile.name, it) }
        }
    }

    /** Re-arms the alarm of one profile, e.g. after its grace factor changed. */
    suspend fun reschedule(profileId: String) {
        val profile = profiles.get(profileId) ?: return
        val state = profiles.getState(profileId)
        if (state.heartbeatState != HeartbeatState.OK) return
        HeartbeatPolicy.deadline(state.lastHeartbeatAt, state.heartbeatIntervalSeconds, profile.heartbeatGrace)
            ?.let { alarms.schedule(profileId, it) }
    }

    fun cancelAlarm(profileId: String) = alarms.cancel(profileId)
}

object HeartbeatPolicy {
    /** Retry period while contact is lost when the heartbeat interval is unknown. */
    const val DEFAULT_RETRY_SECONDS = 15 * 60L

    /** Shortest retry period while contact is lost. */
    const val MIN_RETRY_SECONDS = 60L

    /** Time at which the profile counts as lost, or null if monitoring has not started. */
    fun deadline(lastHeartbeatAt: Long?, intervalSeconds: Long?, grace: Int): Long? {
        if (lastHeartbeatAt == null || intervalSeconds == null || intervalSeconds <= 0) return null
        return lastHeartbeatAt + intervalSeconds * 1000L * grace.coerceAtLeast(1)
    }

    /** Next registration attempt while contact is lost: one heartbeat interval from [now]. */
    fun lostRetryAt(now: Long, intervalSeconds: Long?): Long {
        val seconds = intervalSeconds?.takeIf { it > 0 } ?: DEFAULT_RETRY_SECONDS
        return now + seconds.coerceAtLeast(MIN_RETRY_SECONDS) * 1000L
    }

    /**
     * Watchdog state from a heartbeat's `hb.wd`. A firing Watchdog older than `interval × grace`
     * means Alertmanager (or its delivery to the bridge) is silent.
     */
    fun watchdogState(wd: OmaWatchdog?, grace: Int): WatchdogState = when (wd?.status) {
        null, WatchdogStatus.UNKNOWN -> WatchdogState.UNKNOWN
        WatchdogStatus.RESOLVED -> WatchdogState.NOT_REPORTING
        WatchdogStatus.FIRING -> {
            val age = wd.ageSeconds
            val interval = wd.intervalSeconds
            if (age != null && interval != null && age > interval * grace.coerceAtLeast(1)) {
                WatchdogState.SILENT
            } else {
                WatchdogState.OK
            }
        }
    }

    /**
     * The problem to alarm about, worst first, or null if none. Watchdog problems only count while
     * heartbeats arrive: when contact is lost, the Watchdog state is stale.
     */
    fun problem(heartbeat: HeartbeatState, watchdog: WatchdogState): PipelineProblem? = when {
        heartbeat == HeartbeatState.LOST -> PipelineProblem.LOST_CONTACT
        heartbeat != HeartbeatState.OK -> null
        watchdog == WatchdogState.NOT_REPORTING -> PipelineProblem.PROMETHEUS_DOWN
        watchdog == WatchdogState.SILENT -> PipelineProblem.ALERTMANAGER_SILENT
        else -> null
    }
}
