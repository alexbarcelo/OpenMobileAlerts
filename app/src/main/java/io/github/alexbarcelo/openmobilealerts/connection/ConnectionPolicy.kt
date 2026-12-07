package io.github.alexbarcelo.openmobilealerts.connection

import io.github.alexbarcelo.openmobilealerts.alerts.ConnectionMode

/** What the device is currently connected through. */
data class NetworkSnapshot(
    val connected: Boolean,
    val wifi: Boolean = false,
    val ethernet: Boolean = false,
    val cellular: Boolean = false,
    val vpn: Boolean = false,
)

/** Why no URL of a server can be used right now. */
enum class UnavailableReason {
    NOT_CONFIGURED,
    NO_NETWORK,

    /** Only an internal URL, and the mode allows it on Wi-Fi/Ethernet only. */
    NOT_ON_WIFI,

    /** Only an internal URL, and the mode allows it over a VPN only. */
    NO_VPN,

    /** Only an internal URL, and `AUTO` skips it on mobile data without a VPN. */
    ON_MOBILE_DATA,
}

sealed interface ConnectionPlan {
    data class Unavailable(val reason: UnavailableReason) : ConnectionPlan

    /** Base URLs to try in order. URLs in [probed] are health-checked before use. */
    data class Candidates(val urls: List<String>, val probed: Set<String> = emptySet()) : ConnectionPlan
}

/**
 * Pure decision logic of the connection modes (pull path only). The mode says when the **internal**
 * URL is usable; the external URL is always usable. A server may have only one of them.
 */
object ConnectionPolicy {
    /** Whether [mode] allows the internal URL on [network]. */
    fun internalAllowed(mode: ConnectionMode, network: NetworkSnapshot): Boolean = when (mode) {
        ConnectionMode.ALWAYS -> true
        ConnectionMode.AUTO -> !network.cellular || network.vpn
        ConnectionMode.WIFI_ONLY -> network.wifi || network.ethernet
        ConnectionMode.VPN_ONLY -> network.vpn
    }

    fun plan(mode: ConnectionMode, network: NetworkSnapshot, internalUrl: String, externalUrl: String): ConnectionPlan {
        val internal = internalUrl.trim().takeIf { it.isNotEmpty() }
        val external = externalUrl.trim().takeIf { it.isNotEmpty() }
        if (internal == null && external == null) return ConnectionPlan.Unavailable(UnavailableReason.NOT_CONFIGURED)
        if (!network.connected) return ConnectionPlan.Unavailable(UnavailableReason.NO_NETWORK)

        val useInternal = internal?.takeIf { internalAllowed(mode, network) }
        val urls = listOfNotNull(useInternal, external)
        if (urls.isEmpty()) return ConnectionPlan.Unavailable(blockedReason(mode))
        // AUTO guesses from the transport only, so the internal URL is probed before use.
        val probed = if (mode == ConnectionMode.AUTO && useInternal != null) setOf(useInternal) else emptySet()
        return ConnectionPlan.Candidates(urls, probed)
    }

    /**
     * Base URL to open in a browser: the first candidate (without probing), else the external URL,
     * else the internal one, or null if neither is configured.
     */
    fun browserBaseUrl(mode: ConnectionMode, network: NetworkSnapshot, internalUrl: String, externalUrl: String): String? {
        val plan = plan(mode, network, internalUrl, externalUrl)
        if (plan is ConnectionPlan.Candidates) return plan.urls.first()
        return externalUrl.trim().takeIf { it.isNotEmpty() } ?: internalUrl.trim().takeIf { it.isNotEmpty() }
    }

    private fun blockedReason(mode: ConnectionMode): UnavailableReason = when (mode) {
        ConnectionMode.WIFI_ONLY -> UnavailableReason.NOT_ON_WIFI
        ConnectionMode.VPN_ONLY -> UnavailableReason.NO_VPN
        ConnectionMode.AUTO -> UnavailableReason.ON_MOBILE_DATA
        // ALWAYS never blocks a configured URL.
        ConnectionMode.ALWAYS -> UnavailableReason.NOT_CONFIGURED
    }
}
