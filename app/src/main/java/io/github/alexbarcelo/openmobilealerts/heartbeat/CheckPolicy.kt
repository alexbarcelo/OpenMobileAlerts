package io.github.alexbarcelo.openmobilealerts.heartbeat

import io.github.alexbarcelo.openmobilealerts.alerts.CheckInterval
import io.github.alexbarcelo.openmobilealerts.alerts.CheckState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileStateEntity
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaWatchdog
import io.github.alexbarcelo.openmobilealerts.protocol.WatchdogStatus

/** Outcome of one request to the bridge during a check. */
sealed interface BridgeCallResult {
    data object Ok : BridgeCallResult

    /** Nothing was tried: the connection mode allows no bridge URL now, or there is no endpoint yet. */
    data class Unavailable(val reason: String) : BridgeCallResult

    /** Every allowed URL failed (network error, timeout, server error). */
    data class Unreachable(val message: String) : BridgeCallResult

    /** The bridge (or something in front of it) refused the request: a configuration problem. */
    data class Rejected(val message: String) : BridgeCallResult
}

/** Pure rules of the bridge check (renew the registration, request a heartbeat, wait for it). */
object CheckPolicy {
    /** How long to wait for the requested heartbeat. */
    const val PUSH_WAIT_MS = 10 * 60_000L

    /** Waits that may run out in a row before push delivery counts as failed. */
    const val MAX_MISSES = 2

    /** Failed attempts to reach the bridge must span this long before it counts as unreachable. */
    const val UNREACHABLE_AFTER_MS = 15 * 60_000L

    /** Retry period while trying to reach the bridge, before it counts as unreachable. */
    const val UNREACHABLE_RETRY_MS = 5 * 60_000L

    /** Longest retry period while a check problem is reported. */
    const val FAILED_RETRY_MAX_MS = 60 * 60_000L

    /** A check is due when none is waiting for its heartbeat and its time has come (or never set). */
    fun isDue(state: ProfileStateEntity, now: Long): Boolean =
        state.checkRequestedAt == null && (state.nextCheckAt?.let { now >= it } ?: true)

    /** When the heartbeat requested at [requestedAt] counts as missing. */
    fun deadline(requestedAt: Long): Long = requestedAt + PUSH_WAIT_MS

    /** True if a heartbeat is awaited and its deadline passed (e.g. the alarm was lost). */
    fun isOverdue(state: ProfileStateEntity, now: Long): Boolean =
        state.checkRequestedAt?.let { now >= deadline(it) } ?: false

    fun nextAfterSuccess(now: Long, interval: CheckInterval): Long = now + interval.millis

    /** Next attempt while a check problem is reported: every interval, but at least hourly. */
    fun retryWhileFailing(now: Long, interval: CheckInterval): Long = now + minOf(interval.millis, FAILED_RETRY_MAX_MS)

    fun unreachableLongEnough(failingSince: Long, now: Long): Boolean = now - failingSince >= UNREACHABLE_AFTER_MS

    /**
     * Class of a non-2xx answer from the bridge. Requests the bridge (or a proxy) refuses as such
     * are a configuration problem; everything else may be transient.
     */
    fun classifyStatus(code: Int, message: String): BridgeCallResult = when (code) {
        400, 401, 403, 405, 409 -> BridgeCallResult.Rejected(message)
        else -> BridgeCallResult.Unreachable(message)
    }

    /** Watchdog state straight from `hb.wd.st`: the bridge does the evaluation. */
    fun watchdogState(wd: OmaWatchdog?): WatchdogState = when (wd?.status) {
        null, WatchdogStatus.UNKNOWN -> WatchdogState.UNKNOWN
        WatchdogStatus.FIRING -> WatchdogState.OK
        WatchdogStatus.SILENT -> WatchdogState.SILENT
        WatchdogStatus.RESOLVED -> WatchdogState.NOT_REPORTING
    }

    /** The problem to report, worst first, or null if none. */
    fun problem(state: ProfileStateEntity): PipelineProblem? = when {
        state.checkState == CheckState.PUSH_FAILED -> PipelineProblem.PUSH_FAILED
        state.checkState == CheckState.BRIDGE_REJECTED -> PipelineProblem.BRIDGE_REJECTED
        state.checkState == CheckState.BRIDGE_UNREACHABLE -> PipelineProblem.BRIDGE_UNREACHABLE
        state.watchdogState == WatchdogState.NOT_REPORTING -> PipelineProblem.PROMETHEUS_DOWN
        state.watchdogState == WatchdogState.SILENT -> PipelineProblem.ALERTMANAGER_DOWN
        else -> null
    }
}
