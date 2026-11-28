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
    /** Seconds between the bridge's heartbeat pings; only set for [OmaType.HEARTBEAT]. */
    val heartbeatIntervalSeconds: Long?,
    val items: List<OmaItem>,
    /** Watchdog state reported by the bridge; only set for [OmaType.HEARTBEAT]. */
    val watchdog: OmaWatchdog? = null,
)

/** Watchdog state as seen by the bridge (`hb.wd`). */
enum class WatchdogStatus(val wire: String) {
    FIRING("firing"),
    RESOLVED("resolved"),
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
