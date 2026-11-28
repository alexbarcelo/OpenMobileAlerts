package io.github.alexbarcelo.openmobilealerts.connection

import io.github.alexbarcelo.openmobilealerts.alerts.ConnectionMode
import io.github.alexbarcelo.openmobilealerts.heartbeat.HeartbeatPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectionPolicyTest {
    private val internal = "http://am.lan:9093"
    private val external = "https://am.example.org"
    private val wifi = NetworkSnapshot(connected = true, wifi = true)
    private val cellular = NetworkSnapshot(connected = true, cellular = true)
    private val cellularVpn = NetworkSnapshot(connected = true, cellular = true, vpn = true)
    private val offline = NetworkSnapshot(connected = false)

    private fun plan(mode: ConnectionMode, net: NetworkSnapshot, i: String = internal, e: String = external) =
        ConnectionPolicy.plan(mode, net, i, e)

    @Test
    fun `always tries internal then external without probing`() {
        assertEquals(ConnectionPlan.Candidates(listOf(internal, external), probe = false), plan(ConnectionMode.ALWAYS, cellular))
    }

    @Test
    fun `auto probes and skips internal on cellular`() {
        assertEquals(ConnectionPlan.Candidates(listOf(internal, external), probe = true), plan(ConnectionMode.AUTO, wifi))
        assertEquals(ConnectionPlan.Candidates(listOf(external), probe = true), plan(ConnectionMode.AUTO, cellular))
    }

    @Test
    fun `auto on cellular with only an internal url is unavailable`() {
        assertEquals(
            ConnectionPlan.Unavailable(UnavailableReason.NOT_CONFIGURED),
            plan(ConnectionMode.AUTO, cellular, e = ""),
        )
    }

    @Test
    fun `wifi only requires wifi or ethernet`() {
        assertEquals(ConnectionPlan.Unavailable(UnavailableReason.NOT_ON_WIFI), plan(ConnectionMode.WIFI_ONLY, cellular))
        assertEquals(
            ConnectionPlan.Candidates(listOf(internal, external), probe = false),
            plan(ConnectionMode.WIFI_ONLY, wifi),
        )
        assertEquals(
            ConnectionPlan.Candidates(listOf(internal, external), probe = false),
            plan(ConnectionMode.WIFI_ONLY, NetworkSnapshot(connected = true, ethernet = true)),
        )
    }

    @Test
    fun `vpn only requires a vpn transport`() {
        assertEquals(ConnectionPlan.Unavailable(UnavailableReason.NO_VPN), plan(ConnectionMode.VPN_ONLY, wifi))
        assertEquals(
            ConnectionPlan.Candidates(listOf(internal, external), probe = false),
            plan(ConnectionMode.VPN_ONLY, cellularVpn),
        )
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
    fun `heartbeat deadline is interval times grace after the last beat`() {
        assertEquals(1_000L + 300_000L * 3, HeartbeatPolicy.deadline(1_000L, 300L, 3))
        assertNull(HeartbeatPolicy.deadline(null, 300L, 3))
        assertNull(HeartbeatPolicy.deadline(1_000L, null, 3))
    }
}
