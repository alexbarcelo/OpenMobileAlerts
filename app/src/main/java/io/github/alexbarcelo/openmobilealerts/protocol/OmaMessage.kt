package io.github.alexbarcelo.openmobilealerts.protocol

import java.time.Instant

/** Message type of an OMA v1 push. */
enum class OmaType(val wire: String) {
    ALERT("alert"),
    HEARTBEAT("heartbeat"),
    TEST("test");

    companion object {
        fun fromWire(value: String): OmaType? = entries.firstOrNull { it.wire == value }
    }
}

/** Alert state carried by an item. */
enum class AlertStatus(val wire: String) {
    FIRING("firing"),
    RESOLVED("resolved");

    companion object {
        fun fromWire(value: String): AlertStatus? = entries.firstOrNull { it.wire == value }
    }
}

/** A validated OMA v1 message. */
data class OmaMessage(
    val type: OmaType,
    val sent: Instant,
    val partIndex: Int,
    val partCount: Int,
    val items: List<OmaItem>,
    /** Heartbeat data (`hb`); only set for [OmaType.HEARTBEAT]. */
    val heartbeat: OmaHeartbeat? = null,
) {
    /** Watchdog state reported by the bridge; only set for [OmaType.HEARTBEAT]. */
    val watchdog: OmaWatchdog? get() = heartbeat?.watchdog
}

/** Why the bridge sent a heartbeat (`hb.reason`). */
enum class HeartbeatReason(val wire: String) {
    /** Answer to this device's heartbeat request. */
    REQUEST("request"),

    /** The registration was created or its subscription changed. */
    REGISTER("register"),

    /** The aggregate Watchdog state changed; sent to every device. */
    CHANGE("change");

    companion object {
        /** Unknown or missing values count as [CHANGE], as the protocol requires. */
        fun fromWire(value: String?): HeartbeatReason = entries.firstOrNull { it.wire == value } ?: CHANGE
    }
}

/** The `hb` section of a heartbeat. */
data class OmaHeartbeat(
    val reason: HeartbeatReason,
    /** Echo of the `req` of the heartbeat request; informational. */
    val request: String?,
    val watchdog: OmaWatchdog?,
)

/** Watchdog state as seen by the bridge (`hb.wd`). */
enum class WatchdogStatus(val wire: String) {
    FIRING("firing"),
    RESOLVED("resolved"),

    /** No Watchdog received within the bridge's `watchdog.timeout`: Alertmanager down or not delivering. */
    SILENT("silent"),
    UNKNOWN("unknown");

    companion object {
        /** Unrecognised values count as [UNKNOWN], as the protocol requires. */
        fun fromWire(value: String): WatchdogStatus = entries.firstOrNull { it.wire == value } ?: UNKNOWN
    }
}

data class OmaWatchdog(
    val status: WatchdogStatus,
    /** Seconds since the bridge last received the Watchdog; null if never. */
    val ageSeconds: Long?,
    /** Seconds expected between Watchdog webhooks; null if the bridge did not say. */
    val intervalSeconds: Long?,
    /** Bridge `watchdog.timeout` in seconds; null if the bridge did not say. */
    val timeoutSeconds: Long? = null,
    val fingerprints: List<String>,
)

/** A validated alert item. */
data class OmaItem(
    val fingerprint: String,
    val status: AlertStatus,
    val name: String,
    val severity: String?,
    val summary: String?,
    val labels: Map<String, String>,
    val startsAt: Instant,
    val endsAt: Instant?,
    val groupKey: String?,
)
