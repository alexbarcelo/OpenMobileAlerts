package io.github.alexbarcelo.openmobilealerts.ui.status

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.alexbarcelo.openmobilealerts.R
import io.github.alexbarcelo.openmobilealerts.alerts.CheckInterval
import io.github.alexbarcelo.openmobilealerts.alerts.CheckState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileStateEntity
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileWithState
import io.github.alexbarcelo.openmobilealerts.alerts.PushState
import io.github.alexbarcelo.openmobilealerts.connection.UnavailableReason
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeLeasePolicy
import io.github.alexbarcelo.openmobilealerts.ui.checkIntervalLabel
import io.github.alexbarcelo.openmobilealerts.ui.relativeTime
import io.github.alexbarcelo.openmobilealerts.ui.relativeTimeOrNever

enum class Health { OK, PENDING, PROBLEM }

@Composable
private fun HealthIcon(health: Health) {
    val (icon, tint) = when (health) {
        Health.OK -> Icons.Filled.CheckCircle to MaterialTheme.colorScheme.primary
        Health.PENDING -> Icons.Filled.Info to MaterialTheme.colorScheme.onSurfaceVariant
        Health.PROBLEM -> Icons.Filled.Warning to MaterialTheme.colorScheme.error
    }
    Icon(icon, contentDescription = null, tint = tint)
}

@Composable
private fun StatusRow(title: String, detail: String, health: Health) {
    ListItem(
        supportingContent = { Text(detail) },
        leadingContent = { HealthIcon(health) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(title) }
}

/** Push, bridge and heartbeat state of one profile. */
@Composable
fun ProfileStatusCard(
    item: ProfileWithState,
    busy: Boolean,
    onSendTest: () -> Unit,
    onCheckNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (profile, state) = item
    Card(modifier = modifier.fillMaxWidth()) {
        Text(
            profile.name,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
        )

        val pushHealth = when (state.pushState) {
            PushState.REGISTERED -> Health.OK
            PushState.PENDING, PushState.WAITING_FOR_VAPID -> Health.PENDING
            else -> Health.PROBLEM
        }
        val pushText = when (state.pushState) {
            PushState.NO_DISTRIBUTOR -> stringResource(R.string.push_no_distributor)
            PushState.WAITING_FOR_VAPID -> stringResource(R.string.push_waiting_vapid)
            PushState.PENDING -> stringResource(R.string.push_pending)
            PushState.REGISTERED -> stringResource(R.string.push_registered)
            PushState.FAILED -> stringResource(R.string.push_failed, state.pushError.orEmpty()) +
                distributorHint(state.pushError)?.let { "\n" + stringResource(it) }.orEmpty()
            PushState.UNREGISTERED -> stringResource(R.string.push_unregistered)
        }
        StatusRow(stringResource(R.string.status_push), pushText, pushHealth)

        val now = System.currentTimeMillis()
        val leaseExpiresAt = state.bridgeLeaseExpiresAt
        val leaseExpired = leaseExpiresAt != null && now >= leaseExpiresAt
        // Past half the lease the app should have renewed it: renewals are failing.
        val leaseOverdue = BridgeLeasePolicy.needsRenewal(state.bridgeRegisteredAt, leaseExpiresAt, now)
        val bridgeHealth = when {
            state.pushEndpoint == null -> Health.PENDING
            !state.isBridgeRegistered || leaseOverdue -> Health.PROBLEM
            else -> Health.OK
        }
        val bridgeText = when {
            state.pushEndpoint == null -> stringResource(R.string.bridge_waiting_endpoint)
            !state.isBridgeRegistered -> stringResource(R.string.bridge_not_registered, state.bridgeError.orEmpty())
            leaseExpired -> stringResource(R.string.bridge_lease_expired, relativeTime(leaseExpiresAt), state.bridgeError.orEmpty())
            leaseExpiresAt != null -> {
                val text = stringResource(
                    R.string.bridge_registered_lease,
                    relativeTimeOrNever(state.bridgeRegisteredAt),
                    relativeTime(leaseExpiresAt),
                )
                if (leaseOverdue) stringResource(R.string.bridge_renewal_failing, text, state.bridgeError.orEmpty()) else text
            }
            else -> stringResource(R.string.bridge_registered, relativeTimeOrNever(state.bridgeRegisteredAt))
        }
        StatusRow(stringResource(R.string.status_bridge), bridgeText, bridgeHealth)

        val (checkText, checkHealth) = checkStatus(profile.bridgeCheckInterval, state)
        StatusRow(stringResource(R.string.status_check), checkText, checkHealth)

        if (state.lastHeartbeatAt != null) {
            val wdSeen = relativeTimeOrNever(state.lastWatchdogAt)
            val (wdText, wdHealth) = when (state.watchdogState) {
                WatchdogState.UNKNOWN -> stringResource(R.string.watchdog_unknown) to Health.PENDING
                WatchdogState.OK -> stringResource(R.string.watchdog_ok, wdSeen) to Health.OK
                WatchdogState.SILENT -> stringResource(R.string.watchdog_silent, wdSeen) to Health.PROBLEM
                WatchdogState.NOT_REPORTING -> stringResource(R.string.watchdog_not_reporting, wdSeen) to Health.PROBLEM
            }
            // Reported by the bridge in its last heartbeat; stale while push delivery is failing.
            val shownHealth = if (state.checkState == CheckState.PUSH_FAILED && wdHealth == Health.OK) Health.PENDING else wdHealth
            StatusRow(
                stringResource(R.string.status_watchdog),
                stringResource(R.string.watchdog_as_of, wdText, relativeTime(state.lastHeartbeatAt)),
                shownHealth,
            )
        }

        if (profile.hasAlertmanager) {
            val syncText = state.lastSyncError?.let { stringResource(R.string.sync_error, it) }
                ?: stringResource(R.string.sync_last, relativeTimeOrNever(state.lastSyncAt))
            StatusRow(
                stringResource(R.string.status_sync),
                syncText,
                if (state.lastSyncError == null) Health.OK else Health.PENDING,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onCheckNow, enabled = !busy && profile.hasBridge && state.checkRequestedAt == null) {
                Text(stringResource(R.string.check_now))
            }
            TextButton(onClick = onSendTest, enabled = !busy && state.isBridgeRegistered) {
                Text(stringResource(R.string.send_test_push))
            }
        }
    }
}

/** Text and health of the bridge check of a profile. */
@Composable
private fun checkStatus(interval: CheckInterval, state: ProfileStateEntity): Pair<String, Health> {
    val lastOk = relativeTimeOrNever(state.lastCheckOkAt)
    val error = state.checkError.orEmpty()
    val waiting = state.checkRequestedAt != null
    return when {
        state.checkState == CheckState.PUSH_FAILED ->
            stringResource(R.string.check_push_failed, lastOk) to Health.PROBLEM
        state.checkState == CheckState.BRIDGE_REJECTED ->
            stringResource(R.string.check_rejected, error) to Health.PROBLEM
        state.checkState == CheckState.BRIDGE_UNREACHABLE ->
            stringResource(R.string.check_unreachable, lastOk, error) to Health.PROBLEM
        waiting -> stringResource(R.string.check_waiting, lastOk) to Health.PENDING
        state.checkDeferred ->
            stringResource(R.string.check_deferred, lastOk, deferredReason(error)) to
                (if (state.checkState == CheckState.OK) Health.OK else Health.PENDING)
        state.checkFailingSince != null ->
            stringResource(R.string.check_retrying, lastOk, error) to Health.PENDING
        state.checkState == CheckState.OK ->
            stringResource(R.string.check_ok, lastOk, checkIntervalLabel(interval)) to Health.OK
        else -> stringResource(R.string.check_never) to Health.PENDING
    }
}

@Composable
private fun deferredReason(reason: String): String = when (reason) {
    UnavailableReason.NO_NETWORK.name -> stringResource(R.string.unavailable_no_network)
    UnavailableReason.NOT_ON_WIFI.name -> stringResource(R.string.unavailable_not_on_wifi)
    UnavailableReason.NO_VPN.name -> stringResource(R.string.unavailable_no_vpn)
    UnavailableReason.ON_MOBILE_DATA.name -> stringResource(R.string.unavailable_mobile_data)
    UnavailableReason.NOT_CONFIGURED.name -> stringResource(R.string.unavailable_not_configured)
    else -> stringResource(R.string.unavailable_no_endpoint)
}

/** A highlighted card for an app-level problem with an action. */
@Composable
fun WarningCard(title: String, text: String, action: String?, onAction: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (action != null) {
                TextButton(onClick = onAction) { Text(action) }
            }
        }
    }
}

/** Radio list of installed UnifiedPush distributors. */
@Composable
fun DistributorPicker(state: DistributorState, onSelect: (String) -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    if (state.installed.isEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.no_distributor_installed))
            TextButton(onClick = { uriHandler.openUri(DISTRIBUTORS_URL) }) {
                Text(stringResource(R.string.get_distributor))
            }
        }
        return
    }
    Column {
        state.installed.forEach { pkg ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectable(selected = pkg == state.current, onClick = { onSelect(pkg) }, role = Role.RadioButton),
            ) {
                ListItem(
                    supportingContent = { Text(pkg) },
                    leadingContent = { RadioButton(selected = pkg == state.current, onClick = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                ) { Text(appLabel(context, pkg)) }
            }
        }
    }
}

fun appLabel(context: Context, packageName: String): String = try {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}

const val DISTRIBUTORS_URL = "https://unifiedpush.org/users/distributors/"

/**
 * A hint for a UnifiedPush registration failure, keyed by the `FailedReason` name stored in
 * `pushError`. The distributor only reports a coarse reason (e.g. NextPush with a stale Nextcloud
 * login fails as INTERNAL_ERROR), so point the user at the distributor app.
 */
private fun distributorHint(pushError: String?): Int? = when (pushError) {
    "INTERNAL_ERROR", "ACTION_REQUIRED" -> R.string.push_failed_hint_distributor
    "NETWORK" -> R.string.push_failed_hint_network
    else -> null
}
