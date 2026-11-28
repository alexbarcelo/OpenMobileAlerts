package io.github.alexbarcelo.openmobilealerts.heartbeat

import io.github.alexbarcelo.openmobilealerts.alerts.HeartbeatState
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaWatchdog
import io.github.alexbarcelo.openmobilealerts.protocol.WatchdogStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HeartbeatPolicyTest {
    private fun wd(status: WatchdogStatus, age: Long? = null, interval: Long? = 360) =
        OmaWatchdog(status, age, interval, emptyList())

    @Test
    fun `deadline is interval times grace after the last heartbeat`() {
        assertEquals(1_000L + 300_000L * 3, HeartbeatPolicy.deadline(1_000L, 300, 3))
        assertNull(HeartbeatPolicy.deadline(null, 300, 3))
        assertNull(HeartbeatPolicy.deadline(1_000L, null, 3))
    }

    @Test
    fun `watchdog state from heartbeat`() {
        assertEquals(WatchdogState.UNKNOWN, HeartbeatPolicy.watchdogState(null, 3))
        assertEquals(WatchdogState.UNKNOWN, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.UNKNOWN), 3))
        assertEquals(WatchdogState.NOT_REPORTING, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.RESOLVED, 10), 3))
        assertEquals(WatchdogState.OK, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.FIRING, 42), 3))
        // Exactly interval × grace is still OK; one second more is silent.
        assertEquals(WatchdogState.OK, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.FIRING, 1080), 3))
        assertEquals(WatchdogState.SILENT, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.FIRING, 1081), 3))
        // Without age or interval there is nothing to judge staleness by.
        assertEquals(WatchdogState.OK, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.FIRING, null), 3))
        assertEquals(WatchdogState.OK, HeartbeatPolicy.watchdogState(wd(WatchdogStatus.FIRING, 9999, null), 3))
    }

    @Test
    fun `problem is the worst condition, watchdog only while heartbeats arrive`() {
        assertEquals(PipelineProblem.LOST_CONTACT, HeartbeatPolicy.problem(HeartbeatState.LOST, WatchdogState.NOT_REPORTING))
        assertEquals(PipelineProblem.PROMETHEUS_DOWN, HeartbeatPolicy.problem(HeartbeatState.OK, WatchdogState.NOT_REPORTING))
        assertEquals(PipelineProblem.ALERTMANAGER_SILENT, HeartbeatPolicy.problem(HeartbeatState.OK, WatchdogState.SILENT))
        assertNull(HeartbeatPolicy.problem(HeartbeatState.OK, WatchdogState.OK))
        assertNull(HeartbeatPolicy.problem(HeartbeatState.OK, WatchdogState.UNKNOWN))
        assertNull(HeartbeatPolicy.problem(HeartbeatState.WAITING, WatchdogState.SILENT))
    }
}
