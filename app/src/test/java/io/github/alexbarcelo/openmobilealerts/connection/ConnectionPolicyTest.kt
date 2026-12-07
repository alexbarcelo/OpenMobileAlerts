package io.github.alexbarcelo.openmobilealerts.connection

import io.github.alexbarcelo.openmobilealerts.alerts.ConnectionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionPolicyTest {
    private val internal = "http://am.lan:9093"
    private val external = "https://am.example.org"
    private val wifi = NetworkSnapshot(connected = true, wifi = true)
    private val ethernet = NetworkSnapshot(connected = true, ethernet = true)
    private val cellular = NetworkSnapshot(connected = true, cellular = true)
    private val cellularVpn = NetworkSnapshot(connected = true, cellular = true, vpn = true)
    private val wifiVpn = NetworkSnapshot(connected = true, wifi = true, vpn = true)
    private val offline = NetworkSnapshot(connected = false)

    private fun plan(mode: ConnectionMode, net: NetworkSnapshot, i: String = internal, e: String = external) =
        ConnectionPolicy.plan(mode, net, i, e)

    private fun both(probed: Set<String> = emptySet()) = ConnectionPlan.Candidates(listOf(internal, external), probed)

    private val externalOnly = ConnectionPlan.Candidates(listOf(external))

    @Test
    fun `both urls - the mode gates the internal url only`() {
        val table = listOf(
            Triple(ConnectionMode.ALWAYS, cellular, both()),
            Triple(ConnectionMode.ALWAYS, wifi, both()),
            Triple(ConnectionMode.AUTO, wifi, both(setOf(internal))),
            Triple(ConnectionMode.AUTO, ethernet, both(setOf(internal))),
            Triple(ConnectionMode.AUTO, cellular, externalOnly),
            // A VPN on mobile data (e.g. WireGuard, NetBird) makes the internal URL worth a probe.
            Triple(ConnectionMode.AUTO, cellularVpn, both(setOf(internal))),
            Triple(ConnectionMode.WIFI_ONLY, wifi, both()),
            Triple(ConnectionMode.WIFI_ONLY, ethernet, both()),
            Triple(ConnectionMode.WIFI_ONLY, cellular, externalOnly),
            Triple(ConnectionMode.WIFI_ONLY, cellularVpn, externalOnly),
            Triple(ConnectionMode.VPN_ONLY, cellularVpn, both()),
            Triple(ConnectionMode.VPN_ONLY, wifiVpn, both()),
            Triple(ConnectionMode.VPN_ONLY, wifi, externalOnly),
            Triple(ConnectionMode.VPN_ONLY, cellular, externalOnly),
        )
        for ((mode, net, expected) in table) assertEquals("$mode on $net", expected, plan(mode, net))
    }

    @Test
    fun `internal only - unavailable whenever the mode says so`() {
        val onlyInternal = ConnectionPlan.Candidates(listOf(internal))
        assertEquals(onlyInternal, plan(ConnectionMode.ALWAYS, cellular, e = ""))
        assertEquals(ConnectionPlan.Candidates(listOf(internal), setOf(internal)), plan(ConnectionMode.AUTO, wifi, e = ""))
        assertEquals(
            ConnectionPlan.Unavailable(UnavailableReason.ON_MOBILE_DATA),
            plan(ConnectionMode.AUTO, cellular, e = ""),
        )
        assertEquals(onlyInternal, plan(ConnectionMode.WIFI_ONLY, wifi, e = ""))
        assertEquals(ConnectionPlan.Unavailable(UnavailableReason.NOT_ON_WIFI), plan(ConnectionMode.WIFI_ONLY, cellular, e = ""))
        assertEquals(onlyInternal, plan(ConnectionMode.VPN_ONLY, cellularVpn, e = ""))
        assertEquals(ConnectionPlan.Unavailable(UnavailableReason.NO_VPN), plan(ConnectionMode.VPN_ONLY, wifi, e = ""))
    }

    @Test
    fun `external only - always used, never probed`() {
        for (mode in ConnectionMode.entries) {
            for (net in listOf(wifi, cellular, cellularVpn, ethernet)) {
                assertEquals("$mode on $net", externalOnly, plan(mode, net, i = ""))
            }
        }
    }

    @Test
    fun `offline and unconfigured are unavailable`() {
        assertEquals(ConnectionPlan.Unavailable(UnavailableReason.NO_NETWORK), plan(ConnectionMode.ALWAYS, offline))
        assertEquals(
            ConnectionPlan.Unavailable(UnavailableReason.NOT_CONFIGURED),
            plan(ConnectionMode.ALWAYS, wifi, i = " ", e = ""),
        )
    }

    @Test
    fun `browser url is the first candidate, else the external, else the internal`() {
        assertEquals(internal, ConnectionPolicy.browserBaseUrl(ConnectionMode.ALWAYS, wifi, internal, external))
        assertEquals(external, ConnectionPolicy.browserBaseUrl(ConnectionMode.VPN_ONLY, wifi, internal, external))
        assertEquals(external, ConnectionPolicy.browserBaseUrl(ConnectionMode.ALWAYS, offline, internal, external))
        assertEquals(internal, ConnectionPolicy.browserBaseUrl(ConnectionMode.VPN_ONLY, wifi, internal, ""))
        assertNull(ConnectionPolicy.browserBaseUrl(ConnectionMode.ALWAYS, wifi, "", " "))
    }
}
