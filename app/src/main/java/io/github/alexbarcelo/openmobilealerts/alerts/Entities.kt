package io.github.alexbarcelo.openmobilealerts.alerts

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import java.util.UUID

enum class AuthType { NONE, BASIC, BEARER }

/**
 * When the **internal** URL of a server is usable. The external URL is always usable. Stored names
 * are kept from 0.2 (when the mode gated both URLs) so the database needs no migration of values.
 */
enum class ConnectionMode { AUTO, WIFI_ONLY, VPN_ONLY, ALWAYS }

/** How often the app checks the bridge: renews its registration and asks for a heartbeat push. */
enum class CheckInterval(val seconds: Long) {
    H1(3_600),
    H4(4 * 3_600),
    H8(8 * 3_600),
    D1(86_400),
    D2(2 * 86_400),
    D4(4 * 86_400),
    W1(7 * 86_400),
    ;

    val millis: Long get() = seconds * 1000L

    companion object {
        val DEFAULT = H8
    }
}

/** User-editable configuration of one Alertmanager + bridge pair. */
@Entity(tableName = "profiles")
data class ProfileEntity(
    /** Stable id; also used as the UnifiedPush instance name. */
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val alertmanagerInternalUrl: String = "",
    val alertmanagerExternalUrl: String = "",
    val alertmanagerAuth: AuthType = AuthType.NONE,
    val alertmanagerUsername: String = "",
    val alertmanagerPassword: String = "",
    val alertmanagerToken: String = "",
    val bridgeInternalUrl: String = "",
    val bridgeExternalUrl: String = "",
    val bridgeApiToken: String = "",
    val connectionMode: ConnectionMode = ConnectionMode.AUTO,
    @ColumnInfo(defaultValue = "H8") val bridgeCheckInterval: CheckInterval = CheckInterval.DEFAULT,
    /** Device id at the bridge. Generated once and never changed, so endpoint changes are upserts. */
    val deviceId: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val hasAlertmanager: Boolean
        get() = alertmanagerInternalUrl.isNotBlank() || alertmanagerExternalUrl.isNotBlank()

    val hasBridge: Boolean
        get() = bridgeInternalUrl.isNotBlank() || bridgeExternalUrl.isNotBlank()
}

enum class PushState {
    /** No distributor selected on the device. */
    NO_DISTRIBUTOR,

    /** Registration needs the bridge VAPID key, which could not be fetched yet. */
    WAITING_FOR_VAPID,

    /** Registration requested, waiting for the distributor. */
    PENDING,
    REGISTERED,
    FAILED,
    UNREGISTERED,
}

/**
 * Result of the last bridge check (protocol: renew the registration, then request a heartbeat push).
 * Whether a check is waiting for its heartbeat is [ProfileStateEntity.checkRequestedAt], not a
 * state, so that a failure stays reported while it is being retried.
 */
enum class CheckState {
    /** Never checked. */
    NEVER,

    /** First check requested; waiting for the heartbeat. */
    PENDING,

    /** The bridge answered and the requested heartbeat arrived. */
    OK,

    /** The bridge answered, but no heartbeat push arrived in time (twice). */
    PUSH_FAILED,

    /** The bridge could not be reached, although the connection mode says it should be. */
    BRIDGE_UNREACHABLE,

    /** The bridge refused the request (wrong API token, or a proxy in the way). */
    BRIDGE_REJECTED,
}

/** State of the Watchdog alert (Prometheus → Alertmanager → bridge), as reported in heartbeats. */
enum class WatchdogState {
    /** No heartbeat yet, or the bridge reports the Watchdog as unknown. */
    UNKNOWN,
    OK,

    /** The bridge reports the Watchdog silent (`wd.st = silent`): Alertmanager down or not delivering. */
    SILENT,

    /** The Watchdog resolved: Prometheus stopped evaluating it. */
    NOT_REPORTING,
}

/** Runtime state of a profile, written by push/sync/heartbeat code (never by the editor). */
@Entity(
    tableName = "profile_state",
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ProfileStateEntity(
    @PrimaryKey val profileId: String,
    val vapidPublicKey: String? = null,
    val pushState: PushState = PushState.PENDING,
    val pushError: String? = null,
    val pushEndpoint: String? = null,
    val pushP256dh: String? = null,
    val pushAuth: String? = null,
    /** Endpoint last accepted by the bridge; registered iff equal to [pushEndpoint]. */
    val bridgeRegisteredEndpoint: String? = null,
    val bridgeRegisteredAt: Long? = null,
    /**
     * End of the lease granted by the last successful registration (`registeredAt + ttl`), or null
     * if the bridge reported no `ttl`. The bridge forgets the device after it, and on restart.
     */
    val bridgeLeaseExpiresAt: Long? = null,
    val bridgeError: String? = null,
    /** Local receive time of the last heartbeat. */
    val lastHeartbeatAt: Long? = null,
    /** `sent` of the last applied heartbeat message, for ordering. */
    val lastHeartbeatSent: Long? = null,
    val lastSyncAt: Long? = null,
    val lastSyncError: String? = null,
    val lastTestAt: Long? = null,
    /** Comma-separated Watchdog fingerprints reported in heartbeats; excluded from reconciliation. */
    @ColumnInfo(defaultValue = "") val heartbeatFingerprints: String = "",
    @ColumnInfo(defaultValue = "UNKNOWN") val watchdogState: WatchdogState = WatchdogState.UNKNOWN,
    /** Local estimate (receive time − reported age) of when the bridge last received the Watchdog. */
    val lastWatchdogAt: Long? = null,
    @ColumnInfo(defaultValue = "NEVER") val checkState: CheckState = CheckState.NEVER,
    /** Local time a heartbeat was requested; non-null while waiting for it. */
    val checkRequestedAt: Long? = null,
    /** Waits for a requested heartbeat that ran out in the current round (reset by any heartbeat). */
    @ColumnInfo(defaultValue = "0") val checkMisses: Int = 0,
    /** Local time of the last check attempt that reached the bridge. */
    val lastCheckAttemptAt: Long? = null,
    /** Local time of the last successful check. */
    val lastCheckOkAt: Long? = null,
    /** When the next check is due; null means due now. */
    val nextCheckAt: Long? = null,
    /** Start of the current run of failed attempts to reach the bridge, or null. */
    val checkFailingSince: Long? = null,
    /** Last check error, or why a due check could not run (e.g. `NO_VPN`). */
    val checkError: String? = null,
    /** Whether the last due check was skipped because the connection mode allowed no bridge URL. */
    @ColumnInfo(defaultValue = "0") val checkDeferred: Boolean = false,
) {
    val heartbeatFingerprintSet: Set<String>
        get() = heartbeatFingerprints.split(',').filter { it.isNotEmpty() }.toSet()

    /**
     * The bridge accepted the current endpoint at some point. It does not mean the bridge still
     * holds the lease: it may have expired, or the bridge may have restarted (protocol §4.3.1).
     */
    val isBridgeRegistered: Boolean
        get() = pushEndpoint != null && pushEndpoint == bridgeRegisteredEndpoint
}

/** An alert as known locally, keyed by (profile, fingerprint). */
@Entity(
    tableName = "alerts",
    primaryKeys = ["profileId", "fingerprint"],
    foreignKeys = [
        ForeignKey(
            entity = ProfileEntity::class,
            parentColumns = ["id"],
            childColumns = ["profileId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("profileId"), Index("status")],
)
data class AlertEntity(
    val profileId: String,
    val fingerprint: String,
    val status: AlertStatus,
    val name: String,
    val severity: String?,
    val summary: String?,
    /** Alert labels. Complete when [labelsComplete], otherwise the subset carried by pushes. */
    val labels: Map<String, String>,
    @ColumnInfo(defaultValue = "0") val labelsComplete: Boolean,
    val annotations: Map<String, String>,
    val startsAt: Long,
    val endsAt: Long?,
    val groupKey: String?,
    /** Prometheus `generatorURL`, known only once the alert was seen through Alertmanager sync. */
    val generatorUrl: String? = null,
    /** `sent` (epoch millis) of the last applied update. Older updates are ignored. */
    val lastSent: Long,
    /** Local time of the last state change. */
    val updatedAt: Long,
)
