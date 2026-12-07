package io.github.alexbarcelo.openmobilealerts.heartbeat

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.alexbarcelo.openmobilealerts.alerts.CheckState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileStateEntity
import io.github.alexbarcelo.openmobilealerts.notify.NotificationIds
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import java.time.Clock
import java.util.UUID

/** Posts and clears the per-profile pipeline problem notification. Implemented by `AlertNotifier`. */
interface PipelineNotifier {
    fun showPipelineProblem(profileId: String, profileName: String, problem: PipelineProblem)

    fun clearPipelineProblem(profileId: String)
}

/** Background work the check monitor triggers. Implemented by `SyncScheduler`. */
interface SyncTrigger {
    /** Registers the profile with the bridge again (new lease), retrying with backoff. */
    fun registerWithBridge(profileId: String)

    /** Full sync of one profile, including reconciliation with Alertmanager. */
    fun syncProfile(profileId: String)

    /** Runs the bridge check of one profile if it is due, after [delaySeconds]. */
    fun checkBridge(profileId: String, delaySeconds: Long = 0)
}

/** The two bridge requests of a check. Implemented by `RegistrationManager`. */
interface BridgeChecker {
    /** `POST /api/v1/devices`: renews the lease and proves the bridge is up. */
    suspend fun register(profile: ProfileEntity): BridgeCallResult

    /** `POST /api/v1/devices/{id}/heartbeat`: asks for a heartbeat push to this device. */
    suspend fun requestHeartbeat(profile: ProfileEntity, req: String): BridgeCallResult
}

/** One wake-up alarm per profile: the deadline of the awaited heartbeat. */
interface CheckAlarms {
    fun schedule(profileId: String, triggerAtMillis: Long)

    fun cancel(profileId: String)
}

/** [CheckAlarms] on `AlarmManager.setAndAllowWhileIdle`, delivered to [CheckDeadlineReceiver]. */
class AndroidCheckAlarms(private val context: Context) : CheckAlarms {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    override fun schedule(profileId: String, triggerAtMillis: Long) {
        // Inexact but Doze-proof; a few minutes of slack is fine here.
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent(profileId))
    }

    override fun cancel(profileId: String) {
        alarmManager.cancel(pendingIntent(profileId))
    }

    private fun pendingIntent(profileId: String): PendingIntent {
        val intent = Intent(context, CheckDeadlineReceiver::class.java)
            .setAction(CheckDeadlineReceiver.ACTION_CHECK_DEADLINE)
            .putExtra(CheckDeadlineReceiver.EXTRA_PROFILE_ID, profileId)
        return PendingIntent.getBroadcast(
            context,
            NotificationIds.pipeline(profileId),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/**
 * Phone-initiated monitoring of the bridge, replacing the bridge's periodic heartbeats (0.3.0).
 *
 * Every check interval the app renews its registration (proving the bridge is up and accepts this
 * phone) and asks for a heartbeat push (proving bridge → push server → distributor → app works).
 * Any heartbeat received while one is awaited completes the check: pending heartbeats coalesce at
 * the bridge and push server, so the request id is not matched. A heartbeat missing after
 * [CheckPolicy.PUSH_WAIT_MS] is retried once, then push delivery counts as failed.
 *
 * Every heartbeat also carries the Watchdog state evaluated by the bridge (`hb.wd.st`); the bridge
 * pushes one by itself when that state changes. One persistent notification per profile reports the
 * worst problem (see [CheckPolicy.problem]).
 */
class BridgeCheckMonitor(
    private val profiles: ProfileRepository,
    private val notifier: PipelineNotifier,
    private val checker: BridgeChecker,
    private val sync: SyncTrigger,
    private val alarms: CheckAlarms,
    private val clock: Clock = Clock.systemUTC(),
    private val newRequestId: () -> String = { UUID.randomUUID().toString().take(REQUEST_ID_LENGTH) },
) {
    /** Runs the check of a profile if it is due. Returns true if a check was attempted. */
    suspend fun checkIfDue(profileId: String): Boolean {
        val profile = profiles.get(profileId)?.takeIf { it.hasBridge } ?: return false
        // A lost alarm must not leave the check waiting forever.
        if (CheckPolicy.isOverdue(profiles.getState(profileId), clock.millis())) onDeadline(profileId, retryNow = false)
        if (!CheckPolicy.isDue(profiles.getState(profileId), clock.millis())) return false
        runCheck(profile)
        return true
    }

    /** Runs a check now, whatever its schedule ("Check now"). */
    suspend fun checkNow(profileId: String) {
        val profile = profiles.get(profileId)?.takeIf { it.hasBridge } ?: return
        runCheck(profile)
    }

    private suspend fun runCheck(profile: ProfileEntity) {
        val before = profiles.getState(profile.id)
        val registered = checker.register(profile)
        if (registered != BridgeCallResult.Ok) return onFailure(profile, before, registered)
        val requested = checker.requestHeartbeat(profile, newRequestId())
        if (requested != BridgeCallResult.Ok) return onFailure(profile, before, requested)

        val now = clock.millis()
        val after = profiles.updateState(profile.id) {
            it.copy(
                // The bridge answered: reachability problems are over; push delivery is unknown
                // until the heartbeat arrives, so a reported push failure stays until then.
                checkState = when (it.checkState) {
                    CheckState.PUSH_FAILED, CheckState.OK -> it.checkState
                    else -> CheckState.PENDING
                },
                checkRequestedAt = now,
                lastCheckAttemptAt = now,
                checkFailingSince = null,
                checkError = null,
                checkDeferred = false,
            )
        } ?: return
        alarms.schedule(profile.id, CheckPolicy.deadline(now))
        publish(profile, before, after)
    }

    private suspend fun onFailure(profile: ProfileEntity, before: ProfileStateEntity, result: BridgeCallResult) {
        val now = clock.millis()
        val interval = profile.bridgeCheckInterval
        var retryInMs: Long? = null
        val after = profiles.updateState(profile.id) {
            when (result) {
                BridgeCallResult.Ok -> it
                // Not a failure: the check stays due and runs once a bridge URL is allowed.
                is BridgeCallResult.Unavailable -> it.copy(checkDeferred = true, checkError = result.reason)
                is BridgeCallResult.Rejected -> it.copy(
                    checkState = CheckState.BRIDGE_REJECTED,
                    checkError = result.message,
                    checkRequestedAt = null,
                    lastCheckAttemptAt = now,
                    checkFailingSince = null,
                    checkDeferred = false,
                    nextCheckAt = CheckPolicy.retryWhileFailing(now, interval),
                )
                is BridgeCallResult.Unreachable -> {
                    val since = it.checkFailingSince ?: now
                    val longEnough = CheckPolicy.unreachableLongEnough(since, now)
                    if (!longEnough) retryInMs = CheckPolicy.UNREACHABLE_RETRY_MS
                    it.copy(
                        checkState = if (longEnough) CheckState.BRIDGE_UNREACHABLE else it.checkState,
                        checkError = result.message,
                        checkRequestedAt = null,
                        lastCheckAttemptAt = now,
                        checkFailingSince = since,
                        checkDeferred = false,
                        nextCheckAt = if (longEnough) {
                            CheckPolicy.retryWhileFailing(now, interval)
                        } else {
                            now + CheckPolicy.UNREACHABLE_RETRY_MS
                        },
                    )
                }
            }
        } ?: return
        retryInMs?.let { sync.checkBridge(profile.id, it / 1000) }
        publish(profile, before, after)
    }

    /**
     * Called when the deadline alarm fires. A missing heartbeat is retried once ([retryNow]
     * schedules the retry right away), then push delivery counts as failed.
     */
    suspend fun onDeadline(profileId: String, retryNow: Boolean = true) {
        val profile = profiles.get(profileId) ?: return
        val before = profiles.getState(profileId)
        val requestedAt = before.checkRequestedAt ?: return
        val now = clock.millis()
        if (now < CheckPolicy.deadline(requestedAt)) {
            alarms.schedule(profileId, CheckPolicy.deadline(requestedAt))
            return
        }
        var failed = false
        val after = profiles.updateState(profileId) {
            if (it.checkRequestedAt != requestedAt) return@updateState it
            val misses = it.checkMisses + 1
            if (misses >= CheckPolicy.MAX_MISSES) {
                failed = true
                it.copy(
                    checkState = CheckState.PUSH_FAILED,
                    checkRequestedAt = null,
                    checkMisses = 0,
                    nextCheckAt = CheckPolicy.retryWhileFailing(now, profile.bridgeCheckInterval),
                )
            } else {
                it.copy(checkRequestedAt = null, checkMisses = misses, nextCheckAt = null)
            }
        } ?: return
        if (!failed && retryNow) sync.checkBridge(profileId)
        publish(profile, before, after)
    }

    /** Any heartbeat: completes an awaited check, and updates the Watchdog state. */
    suspend fun onHeartbeat(profileId: String, message: OmaMessage) {
        require(message.type == OmaType.HEARTBEAT) { "not a heartbeat message: ${message.type}" }
        val profile = profiles.get(profileId) ?: return
        val before = profiles.getState(profileId)
        val sent = message.sent.toEpochMilli()
        val now = clock.millis()
        val wd = message.watchdog
        var completed = false
        var recovered = false
        val after = profiles.updateState(profileId) { current ->
            var s = current.copy(lastHeartbeatAt = now)
            // Any heartbeat proves push delivery works now, so it also ends a reported push failure.
            if (current.checkRequestedAt != null || current.checkState == CheckState.PUSH_FAILED) {
                completed = current.checkRequestedAt != null
                recovered = current.checkState == CheckState.PUSH_FAILED
                s = s.copy(
                    checkState = CheckState.OK,
                    checkRequestedAt = null,
                    checkMisses = 0,
                    lastCheckOkAt = now,
                    nextCheckAt = CheckPolicy.nextAfterSuccess(now, profile.bridgeCheckInterval),
                )
            }
            val last = current.lastHeartbeatSent
            if (last == null || sent > last) {
                s = s.copy(
                    lastHeartbeatSent = sent,
                    heartbeatFingerprints = (current.heartbeatFingerprintSet + wd?.fingerprints.orEmpty()).joinToString(","),
                    watchdogState = CheckPolicy.watchdogState(wd),
                    lastWatchdogAt = wd?.ageSeconds?.let { now - it * 1000L } ?: current.lastWatchdogAt,
                )
            }
            s
        } ?: return

        if (completed) alarms.cancel(profileId)
        if (profile.hasBridge && BridgeLeasePolicy.needsRenewal(after.bridgeRegisteredAt, after.bridgeLeaseExpiresAt, now)) {
            sync.registerWithBridge(profileId)
        }
        // Pushes may have been lost while delivery failed: reconcile now.
        if (recovered && profile.hasAlertmanager) sync.syncProfile(profileId)
        publish(profile, before, after)
    }

    /** Makes the next sync run a check, e.g. after the profile was edited. */
    suspend fun markDue(profileId: String) {
        profiles.updateState(profileId) { it.copy(nextCheckAt = null, checkDeferred = false) }
    }

    /** Re-arms deadlines after boot or app update, and re-posts reported problems. */
    suspend fun restoreAll() {
        for ((profile, state) in profiles.getAllWithState()) {
            state.checkRequestedAt?.let { alarms.schedule(profile.id, CheckPolicy.deadline(it)) }
            CheckPolicy.problem(state)?.let { notifier.showPipelineProblem(profile.id, profile.name, it) }
        }
    }

    fun cancel(profileId: String) = alarms.cancel(profileId)

    /** Posts the notification only when the reported problem changes, so it does not re-alert. */
    private fun publish(profile: ProfileEntity, before: ProfileStateEntity, after: ProfileStateEntity) {
        val old = CheckPolicy.problem(before)
        val new = CheckPolicy.problem(after)
        if (old == new) return
        if (new == null) {
            notifier.clearPipelineProblem(profile.id)
        } else {
            notifier.showPipelineProblem(profile.id, profile.name, new)
        }
    }

    private companion object {
        const val REQUEST_ID_LENGTH = 8
    }
}
