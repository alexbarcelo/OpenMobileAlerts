package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.alerts.HeartbeatState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.notify.AlertNotifier
import io.github.alexbarcelo.openmobilealerts.notify.NotificationIds
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import io.github.alexbarcelo.openmobilealerts.protocol.OmaWatchdog
import io.github.alexbarcelo.openmobilealerts.protocol.WatchdogStatus
import java.time.Clock

/**
 * Dead man's switch on the bridge's heartbeat pings, plus the Watchdog state they carry.
 *
 * Every heartbeat pushes the "lost contact" alarm to `now + interval × grace`. The Watchdog section
 * of each heartbeat says whether Prometheus → Alertmanager → bridge still works; see
 * [HeartbeatPolicy.watchdogState]. One persistent notification per profile reports the worst
 * problem: lost contact, then Prometheus not reporting, then Alertmanager silent.
 */
class HeartbeatMonitor(
    private val context: Context,
    private val profiles: ProfileRepository,
    private val notifier: AlertNotifier,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    suspend fun onHeartbeat(profileId: String, message: OmaMessage) {
        require(message.type == OmaType.HEARTBEAT) { "not a heartbeat message: ${message.type}" }
        val profile = profiles.get(profileId) ?: return
        val sent = message.sent.toEpochMilli()
        val now = clock.millis()
        val wd = message.watchdog
        var applied = false
        val state = profiles.updateState(profileId) { current ->
            val last = current.lastHeartbeatSent
            if (last != null && sent <= last) return@updateState current
            applied = true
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
        if (!applied) return

        HeartbeatPolicy.deadline(now, state.heartbeatIntervalSeconds, profile.heartbeatGrace)
            ?.let { schedule(profileId, it) }
        showOrClear(profileId, profile.name, HeartbeatPolicy.problem(state.heartbeatState, state.watchdogState))
    }

    private fun showOrClear(profileId: String, profileName: String, problem: PipelineProblem?) {
        if (problem == null) {
            notifier.clearHeartbeatLost(profileId)
        } else {
            notifier.showHeartbeatLost(profileId, profileName, problem)
        }
    }

    /** Called when the alarm fires. Raises the alarm unless a heartbeat arrived meanwhile. */
    suspend fun onAlarm(profileId: String) {
        val profile = profiles.get(profileId) ?: return
        val current = profiles.getState(profileId)
        if (current.heartbeatState != HeartbeatState.OK) return
        val deadline = HeartbeatPolicy.deadline(
            current.lastHeartbeatAt,
            current.heartbeatIntervalSeconds,
            profile.heartbeatGrace,
        ) ?: return
        if (deadline > clock.millis()) {
            schedule(profileId, deadline)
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
        }
    }

    /** Re-arms alarms after boot or app update, and re-posts alarms that were already raised. */
    suspend fun restoreAll() {
        for ((profile, state) in profiles.getAllWithState()) {
            if (state.heartbeatState == HeartbeatState.OK) {
                HeartbeatPolicy.deadline(state.lastHeartbeatAt, state.heartbeatIntervalSeconds, profile.heartbeatGrace)
                    ?.let { schedule(profile.id, it) }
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
            ?.let { schedule(profileId, it) }
    }

    fun cancelAlarm(profileId: String) {
        alarmManager.cancel(pendingIntent(profileId))
    }

    private fun schedule(profileId: String, triggerAtMillis: Long) {
        // Inexact but Doze-proof; a few minutes of slack is fine for a dead man's switch.
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent(profileId))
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

object HeartbeatPolicy {
    /** Time at which the profile counts as lost, or null if monitoring has not started. */
    fun deadline(lastHeartbeatAt: Long?, intervalSeconds: Long?, grace: Int): Long? {
        if (lastHeartbeatAt == null || intervalSeconds == null || intervalSeconds <= 0) return null
        return lastHeartbeatAt + intervalSeconds * 1000L * grace.coerceAtLeast(1)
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
