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

enum class UnavailableReason { NOT_CONFIGURED, NO_NETWORK, NOT_ON_WIFI, NO_VPN }

sealed interface ConnectionPlan {
    data class Unavailable(val reason: UnavailableReason) : ConnectionPlan

    /** Base URLs to try in order. With [probe], each one is health-checked before use. */
    data class Candidates(val urls: List<String>, val probe: Boolean) : ConnectionPlan
}

/** Pure decision logic of the connection modes (pull path only). */
object ConnectionPolicy {
    fun plan(mode: ConnectionMode, network: NetworkSnapshot, internalUrl: String, externalUrl: String): ConnectionPlan {
        val internal = internalUrl.trim().takeIf { it.isNotEmpty() }
        val external = externalUrl.trim().takeIf { it.isNotEmpty() }
        if (internal == null && external == null) return ConnectionPlan.Unavailable(UnavailableReason.NOT_CONFIGURED)
        if (!network.connected) return ConnectionPlan.Unavailable(UnavailableReason.NO_NETWORK)

        val both = listOfNotNull(internal, external)
        val plan = when (mode) {
            ConnectionMode.ALWAYS -> ConnectionPlan.Candidates(both, probe = false)
            ConnectionMode.AUTO -> ConnectionPlan.Candidates(
                listOfNotNull(internal.takeIf { !network.cellular }, external),
                probe = true,
            )
            ConnectionMode.WIFI_ONLY ->
                if (network.wifi || network.ethernet) {
                    ConnectionPlan.Candidates(both, probe = false)
                } else {
                    ConnectionPlan.Unavailable(UnavailableReason.NOT_ON_WIFI)
                }
            ConnectionMode.VPN_ONLY ->
                if (network.vpn) {
                    ConnectionPlan.Candidates(both, probe = false)
                } else {
                    ConnectionPlan.Unavailable(UnavailableReason.NO_VPN)
                }
        }
        return if (plan is ConnectionPlan.Candidates && plan.urls.isEmpty()) {
            ConnectionPlan.Unavailable(UnavailableReason.NOT_CONFIGURED)
        } else {
            plan
        }
    }
}
