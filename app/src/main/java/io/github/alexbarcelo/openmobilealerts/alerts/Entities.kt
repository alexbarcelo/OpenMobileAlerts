package io.github.alexbarcelo.openmobilealerts.alerts

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import java.util.UUID

enum class AuthType { NONE, BASIC, BEARER }

enum class ConnectionMode { AUTO, WIFI_ONLY, VPN_ONLY, ALWAYS }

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
    val heartbeatGrace: Int = DEFAULT_HEARTBEAT_GRACE,
    /** Device id at the bridge. Generated once and never changed, so endpoint changes are upserts. */
    val deviceId: String = UUID.randomUUID().toString(),
    val createdAt: Long = System.currentTimeMillis(),
) {
    val hasAlertmanager: Boolean
        get() = alertmanagerInternalUrl.isNotBlank() || alertmanagerExternalUrl.isNotBlank()

    val hasBridge: Boolean
        get() = bridgeInternalUrl.isNotBlank() || bridgeExternalUrl.isNotBlank()

    companion object {
        const val DEFAULT_HEARTBEAT_GRACE = 4
    }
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

/** State of the bridge heartbeat pings (bridge → push server → phone). */
enum class HeartbeatState {
    /** No heartbeat received yet; monitoring has not started. */
    WAITING,
    OK,

    /** No heartbeat within interval x grace. */
    LOST,
}

/** State of the Watchdog alert (Prometheus → Alertmanager → bridge), as reported in heartbeats. */
enum class WatchdogState {
    /** No heartbeat yet, or the bridge has never received a Watchdog. */
    UNKNOWN,
    OK,

    /** The bridge has not received the Watchdog within its interval x grace. */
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
    val heartbeatState: HeartbeatState = HeartbeatState.WAITING,
    /** Local receive time of the last heartbeat. */
    val lastHeartbeatAt: Long? = null,
    /** `sent` of the last applied heartbeat message, for ordering. */
    val lastHeartbeatSent: Long? = null,
    val heartbeatIntervalSeconds: Long? = null,
    val lastSyncAt: Long? = null,
    val lastSyncError: String? = null,
    val lastTestAt: Long? = null,
    /** Comma-separated Watchdog fingerprints reported in heartbeats; excluded from reconciliation. */
    @ColumnInfo(defaultValue = "") val heartbeatFingerprints: String = "",
    @ColumnInfo(defaultValue = "UNKNOWN") val watchdogState: WatchdogState = WatchdogState.UNKNOWN,
    /** Local estimate (receive time − reported age) of when the bridge last received the Watchdog. */
    val lastWatchdogAt: Long? = null,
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
    /** `sent` (epoch millis) of the last applied update. Older updates are ignored. */
    val lastSent: Long,
    /** Local time of the last state change. */
    val updatedAt: Long,
)
