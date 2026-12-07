package io.github.alexbarcelo.openmobilealerts.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.alexbarcelo.openmobilealerts.MainActivity
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.AlertEntity
import io.github.alexbarcelo.openmobilealerts.alerts.AlertSink
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.heartbeat.PipelineNotifier

/** Posts and cancels all notifications of the app. */
class AlertNotifier(
    private val context: Context,
    private val profiles: ProfileRepository,
) : AlertSink, PipelineNotifier {
    private val manager = NotificationManagerCompat.from(context)

    fun createChannels() {
        val channels = listOf(
            NotificationChannel(
                CHANNEL_CRITICAL,
                context.getString(R.string.channel_critical),
                NotificationManager.IMPORTANCE_HIGH,
            ),
            NotificationChannel(
                CHANNEL_WARNING,
                context.getString(R.string.channel_warning),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
            NotificationChannel(
                CHANNEL_INFO,
                context.getString(R.string.channel_info),
                NotificationManager.IMPORTANCE_LOW,
            ),
            NotificationChannel(
                CHANNEL_HEARTBEAT,
                context.getString(R.string.channel_heartbeat),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply { description = context.getString(R.string.channel_heartbeat_description) },
            NotificationChannel(
                CHANNEL_STATUS,
                context.getString(R.string.channel_status),
                NotificationManager.IMPORTANCE_DEFAULT,
            ),
        )
        manager.createNotificationChannels(channels)
    }

    fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return manager.areNotificationsEnabled()
    }

    override suspend fun showFiring(alert: AlertEntity, alertAgain: Boolean) {
        val profileName = profiles.get(alert.profileId)?.name.orEmpty()
        val group = NotificationIds.group(alert.profileId, alert.groupKey)
        val title = buildString {
            append(alert.name)
            alert.severity?.let { append(" · ").append(it) }
        }
        val notification = NotificationCompat.Builder(context, channelFor(alert.severity))
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title)
            .setContentText(alert.summary ?: profileName)
            .setSubText(profileName)
            .setStyle(NotificationCompat.BigTextStyle().bigText(alert.summary ?: profileName))
            .setWhen(alert.startsAt)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(priorityFor(alert.severity))
            .setGroup(group)
            .setOnlyAlertOnce(!alertAgain)
            .setAutoCancel(false)
            .setContentIntent(openIntent(alert.profileId, alert.fingerprint))
            .build()
        val id = NotificationIds.alert(alert.profileId, alert.fingerprint)
        if (post(id, notification)) updateGroupSummary(group, profileName, posted = id)
    }

    override suspend fun clear(alert: AlertEntity) {
        val id = NotificationIds.alert(alert.profileId, alert.fingerprint)
        manager.cancel(id)
        val profileName = profiles.get(alert.profileId)?.name.orEmpty()
        updateGroupSummary(NotificationIds.group(alert.profileId, alert.groupKey), profileName, cancelled = id)
    }

    /**
     * Keeps one summary per group while it has two or more alert notifications. Posting and
     * cancelling are asynchronous, so [activeNotifications][NotificationManagerCompat.getActiveNotifications]
     * may not reflect the change just made: it is applied on top via [posted] / [cancelled].
     */
    private fun updateGroupSummary(group: String, profileName: String, posted: Int? = null, cancelled: Int? = null) {
        val summaryId = NotificationIds.groupSummary(group)
        val ids = manager.activeNotifications
            .filter { it.notification.group == group && it.id != summaryId }
            .mapTo(mutableSetOf()) { it.id }
        posted?.let { ids += it }
        cancelled?.let { ids -= it }
        val children = ids.size
        if (children < 2) {
            manager.cancel(summaryId)
            return
        }
        val summary = NotificationCompat.Builder(context, CHANNEL_WARNING)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(context.resources.getQuantityString(R.plurals.notification_group_title, children, children))
            .setSubText(profileName)
            .setGroup(group)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent(null, null))
            .build()
        post(summaryId, summary)
    }

    /** Posts (or replaces) the profile's persistent pipeline problem notification. */
    override fun showPipelineProblem(profileId: String, profileName: String, problem: PipelineProblem) {
        val (title, text) = when (problem) {
            PipelineProblem.PUSH_FAILED -> R.string.problem_push_failed_title to R.string.problem_push_failed_text
            PipelineProblem.BRIDGE_REJECTED -> R.string.problem_bridge_rejected_title to R.string.problem_bridge_rejected_text
            PipelineProblem.BRIDGE_UNREACHABLE -> R.string.problem_bridge_unreachable_title to R.string.problem_bridge_unreachable_text
            PipelineProblem.PROMETHEUS_DOWN -> R.string.watchdog_not_reporting_title to R.string.watchdog_not_reporting_text
            PipelineProblem.ALERTMANAGER_DOWN -> R.string.watchdog_silent_title to R.string.watchdog_silent_text
        }.let { (t, x) -> context.getString(t, profileName) to context.getString(x) }
        val notification = NotificationCompat.Builder(context, CHANNEL_HEARTBEAT)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(openIntent(null, null))
            .build()
        post(NotificationIds.pipeline(profileId), notification)
    }

    override fun clearPipelineProblem(profileId: String) {
        manager.cancel(NotificationIds.pipeline(profileId))
    }

    fun showTestReceived(profileId: String, profileName: String) {
        val notification = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(context.getString(R.string.test_received_title))
            .setContentText(context.getString(R.string.test_received_text, profileName))
            .setAutoCancel(true)
            .setContentIntent(openIntent(null, null))
            .build()
        post(NotificationIds.test(profileId), notification)
    }

    /** Removes every notification belonging to a profile (used when it is deleted). */
    fun clearProfile(profileId: String) {
        val prefix = "oma:$profileId:"
        manager.activeNotifications
            .filter { it.notification.group?.startsWith(prefix) == true }
            .forEach { manager.cancel(it.id) }
        manager.cancel(NotificationIds.pipeline(profileId))
        manager.cancel(NotificationIds.test(profileId))
    }

    /** Posts a notification; returns false when notifications are not allowed. */
    @SuppressLint("MissingPermission") // checked by canNotify()
    private fun post(id: Int, notification: android.app.Notification): Boolean {
        if (!canNotify()) return false
        return try {
            manager.notify(id, notification)
            true
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call.
            false
        }
    }

    private fun openIntent(profileId: String?, fingerprint: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (profileId != null && fingerprint != null) {
                putExtra(MainActivity.EXTRA_PROFILE_ID, profileId)
                putExtra(MainActivity.EXTRA_FINGERPRINT, fingerprint)
            }
        }
        val requestCode = if (profileId != null && fingerprint != null) NotificationIds.alert(profileId, fingerprint) else 0
        return PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val CHANNEL_CRITICAL = "alerts_critical"
        const val CHANNEL_WARNING = "alerts_warning"
        const val CHANNEL_INFO = "alerts_info"
        /** Pipeline problems. The id is kept from 0.2 so users' channel settings survive. */
        const val CHANNEL_HEARTBEAT = "heartbeat_lost"
        const val CHANNEL_STATUS = "status"

        fun channelFor(severity: String?): String = when (severity?.lowercase()) {
            "critical" -> CHANNEL_CRITICAL
            "warning" -> CHANNEL_WARNING
            else -> CHANNEL_INFO
        }

        private fun priorityFor(severity: String?): Int = when (channelFor(severity)) {
            CHANNEL_CRITICAL -> NotificationCompat.PRIORITY_HIGH
            CHANNEL_WARNING -> NotificationCompat.PRIORITY_DEFAULT
            else -> NotificationCompat.PRIORITY_LOW
        }
    }
}

/** What the persistent pipeline notification reports, worst first. */
enum class PipelineProblem {
    /** The bridge answered a check, but the requested heartbeat push never arrived. */
    PUSH_FAILED,

    /** The bridge refused the check (API token, or a proxy in the way). */
    BRIDGE_REJECTED,

    /** The bridge could not be reached for a while, although the connection mode allows it. */
    BRIDGE_UNREACHABLE,

    /** The Watchdog resolved: Prometheus stopped evaluating rules. */
    PROMETHEUS_DOWN,

    /** The bridge has not received the Watchdog in time: Alertmanager down or not delivering. */
    ALERTMANAGER_DOWN,
}
