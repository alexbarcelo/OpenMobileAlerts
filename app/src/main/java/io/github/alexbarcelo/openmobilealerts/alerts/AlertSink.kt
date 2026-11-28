package io.github.alexbarcelo.openmobilealerts.alerts

/** Receives the user-visible side effects of alert state changes (notifications). */
interface AlertSink {
    /**
     * Show or update the notification of a firing alert.
     * [alertAgain] is false when the alert was already firing (silent update).
     */
    suspend fun showFiring(alert: AlertEntity, alertAgain: Boolean)

    /** Remove the notification of an alert that is no longer firing. */
    suspend fun clear(alert: AlertEntity)
}
