package io.github.alexbarcelo.openmobilealerts.heartbeat

import io.github.alexbarcelo.openmobilealerts.alerts.CheckInterval
import io.github.alexbarcelo.openmobilealerts.alerts.CheckState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileDao
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileStateEntity
import io.github.alexbarcelo.openmobilealerts.alerts.TransactionRunner
import io.github.alexbarcelo.openmobilealerts.alerts.WatchdogState
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.HeartbeatReason
import io.github.alexbarcelo.openmobilealerts.protocol.OmaHeartbeat
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import io.github.alexbarcelo.openmobilealerts.protocol.OmaWatchdog
import io.github.alexbarcelo.openmobilealerts.protocol.WatchdogStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class BridgeCheckMonitorTest {
    private val t0: Instant = Instant.parse("2026-12-07T10:00:00Z")
    private val clock = MutableClock(t0)
    private val profiles = ProfileRepository(
        FakeProfileDao(),
        object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        },
    )
    private val notifier = RecordingNotifier()
    private val checker = FakeChecker()
    private val sync = RecordingSync()
    private val alarms = RecordingAlarms()
    private val monitor = BridgeCheckMonitor(profiles, notifier, checker, sync, alarms, clock) { "req1" }

    private val profile = ProfileEntity(
        id = "p1",
        name = "prod",
        bridgeExternalUrl = "https://bridge.example.org",
        alertmanagerExternalUrl = "https://am.example.org",
        bridgeCheckInterval = CheckInterval.H8,
    )

    private suspend fun state() = profiles.getState("p1")

    private fun now() = clock.millis()

    private fun advance(ms: Long) {
        clock.now = clock.now.plusMillis(ms)
    }

    private fun heartbeat(
        sent: Instant = clock.now,
        st: WatchdogStatus = WatchdogStatus.FIRING,
        reason: HeartbeatReason = HeartbeatReason.REQUEST,
    ) = OmaMessage(
        OmaType.HEARTBEAT,
        sent,
        1,
        1,
        emptyList(),
        OmaHeartbeat(reason, null, OmaWatchdog(st, ageSeconds = 30, intervalSeconds = 900, fingerprints = listOf("wd1"))),
    )

    @Test
    fun `due computation`() {
        val base = ProfileStateEntity("p1")
        assertTrue(CheckPolicy.isDue(base, 0))
        assertFalse(CheckPolicy.isDue(base.copy(nextCheckAt = 100), 99))
        assertTrue(CheckPolicy.isDue(base.copy(nextCheckAt = 100), 100))
        assertFalse("waiting for a heartbeat", CheckPolicy.isDue(base.copy(checkRequestedAt = 1), Long.MAX_VALUE))
        assertTrue(CheckPolicy.isOverdue(base.copy(checkRequestedAt = 0), CheckPolicy.PUSH_WAIT_MS))
        assertEquals(60 * 60_000L, CheckPolicy.retryWhileFailing(0, CheckInterval.W1))
        assertEquals(60 * 60_000L, CheckPolicy.retryWhileFailing(0, CheckInterval.H1))
        assertEquals(8 * 3_600_000L, CheckPolicy.nextAfterSuccess(0, CheckInterval.H8))
    }

    @Test
    fun `status classes`() {
        assertTrue(CheckPolicy.classifyStatus(401, "x") is BridgeCallResult.Rejected)
        assertTrue(CheckPolicy.classifyStatus(403, "x") is BridgeCallResult.Rejected)
        assertTrue(CheckPolicy.classifyStatus(404, "x") is BridgeCallResult.Unreachable)
        assertTrue(CheckPolicy.classifyStatus(502, "x") is BridgeCallResult.Unreachable)
    }

    @Test
    fun `a due check registers, requests a heartbeat and arms the deadline`() = runTest {
        profiles.save(profile)

        assertTrue(monitor.checkIfDue("p1"))

        assertEquals(listOf("register:p1", "heartbeat:p1:req1"), checker.calls)
        assertEquals(CheckState.PENDING, state().checkState)
        assertEquals(now(), state().checkRequestedAt)
        assertEquals(listOf(now() + CheckPolicy.PUSH_WAIT_MS), alarms.scheduled)
        // Not due again while waiting.
        assertFalse(monitor.checkIfDue("p1"))
    }

    @Test
    fun `any heartbeat after the request completes the check`() = runTest {
        profiles.save(profile)
        monitor.checkIfDue("p1")
        advance(30_000)

        // Not the requested one (a Watchdog change), but it proves delivery: pending heartbeats coalesce.
        monitor.onHeartbeat("p1", heartbeat(reason = HeartbeatReason.CHANGE))

        val s = state()
        assertEquals(CheckState.OK, s.checkState)
        assertNull(s.checkRequestedAt)
        assertEquals(now(), s.lastCheckOkAt)
        assertEquals(now() + CheckInterval.H8.millis, s.nextCheckAt)
        assertEquals(listOf("cancel:p1"), alarms.cancelled)
        assertEquals(WatchdogState.OK, s.watchdogState)
        assertTrue(notifier.events.isEmpty())

        advance(CheckInterval.H8.millis - 1)
        assertFalse(monitor.checkIfDue("p1"))
        advance(1)
        assertTrue(monitor.checkIfDue("p1"))
    }

    @Test
    fun `a missing heartbeat is retried once, then push delivery failed`() = runTest {
        profiles.save(profile)
        monitor.checkIfDue("p1")

        advance(CheckPolicy.PUSH_WAIT_MS)
        monitor.onDeadline("p1")
        assertEquals(listOf("check:p1:0"), sync.events)
        assertEquals(1, state().checkMisses)
        assertTrue(notifier.events.isEmpty())

        assertTrue(monitor.checkIfDue("p1"))
        advance(CheckPolicy.PUSH_WAIT_MS)
        monitor.onDeadline("p1")

        val s = state()
        assertEquals(CheckState.PUSH_FAILED, s.checkState)
        assertEquals(now() + 60 * 60_000L, s.nextCheckAt)
        assertEquals(listOf("show:p1:${PipelineProblem.PUSH_FAILED}"), notifier.events)
    }

    @Test
    fun `an early deadline alarm only re-arms`() = runTest {
        profiles.save(profile)
        monitor.checkIfDue("p1")
        val requestedAt = now()
        alarms.scheduled.clear()

        advance(60_000)
        monitor.onDeadline("p1")

        assertEquals(requestedAt, state().checkRequestedAt)
        assertEquals(listOf(requestedAt + CheckPolicy.PUSH_WAIT_MS), alarms.scheduled)
    }

    @Test
    fun `a heartbeat ends a push failure, reconciles, and clears the notification`() = runTest {
        profiles.save(profile)
        repeat(2) {
            monitor.checkIfDue("p1")
            advance(CheckPolicy.PUSH_WAIT_MS)
            monitor.onDeadline("p1")
        }
        assertEquals(CheckState.PUSH_FAILED, state().checkState)
        sync.events.clear()

        monitor.onHeartbeat("p1", heartbeat(reason = HeartbeatReason.CHANGE))

        assertEquals(CheckState.OK, state().checkState)
        assertEquals("clear:p1", notifier.events.last())
        assertEquals(listOf("sync:p1"), sync.events)
    }

    @Test
    fun `a lost deadline alarm is caught by the next due check`() = runTest {
        profiles.save(profile)
        monitor.checkIfDue("p1")
        checker.calls.clear()

        advance(CheckPolicy.PUSH_WAIT_MS + 1)
        // No alarm delivered; the sync notices the overdue wait and retries at once.
        assertTrue(monitor.checkIfDue("p1"))
        assertEquals(1, state().checkMisses)
        assertEquals(listOf("register:p1", "heartbeat:p1:req1"), checker.calls)
    }

    @Test
    fun `unreachable bridge is reported only after 15 minutes of failures`() = runTest {
        profiles.save(profile)
        checker.registerResult = BridgeCallResult.Unreachable("timeout")

        repeat(3) {
            assertTrue(monitor.checkIfDue("p1"))
            assertEquals(now() + CheckPolicy.UNREACHABLE_RETRY_MS, state().nextCheckAt)
            assertTrue(notifier.events.isEmpty())
            advance(CheckPolicy.UNREACHABLE_RETRY_MS)
        }
        assertEquals(List(3) { "check:p1:300" }, sync.events)
        assertTrue(monitor.checkIfDue("p1"))

        assertEquals(CheckState.BRIDGE_UNREACHABLE, state().checkState)
        assertEquals(listOf("show:p1:${PipelineProblem.BRIDGE_UNREACHABLE}"), notifier.events)

        // Reaching the bridge again ends it; the check waits for its heartbeat.
        checker.registerResult = BridgeCallResult.Ok
        advance(60 * 60_000L)
        assertTrue(monitor.checkIfDue("p1"))
        assertEquals(CheckState.PENDING, state().checkState)
        assertNull(state().checkFailingSince)
        assertEquals("clear:p1", notifier.events.last())
    }

    @Test
    fun `rejection is reported at once`() = runTest {
        profiles.save(profile)
        checker.heartbeatResult = BridgeCallResult.Rejected("HTTP 401: unauthorized")

        monitor.checkIfDue("p1")

        assertEquals(CheckState.BRIDGE_REJECTED, state().checkState)
        assertEquals("HTTP 401: unauthorized", state().checkError)
        assertEquals(listOf("show:p1:${PipelineProblem.BRIDGE_REJECTED}"), notifier.events)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test
    fun `no allowed bridge url defers the check without alarming`() = runTest {
        profiles.save(profile)
        checker.registerResult = BridgeCallResult.Unavailable("NO_VPN")

        monitor.checkIfDue("p1")

        val s = state()
        assertTrue(s.checkDeferred)
        assertEquals("NO_VPN", s.checkError)
        assertEquals(CheckState.NEVER, s.checkState)
        assertTrue(CheckPolicy.isDue(s, now()))
        assertTrue(notifier.events.isEmpty())
        assertTrue(sync.events.isEmpty())
    }

    @Test
    fun `watchdog state comes straight from the bridge, worst problem first`() = runTest {
        profiles.save(profile)

        monitor.onHeartbeat("p1", heartbeat(st = WatchdogStatus.SILENT, reason = HeartbeatReason.CHANGE))
        assertEquals(WatchdogState.SILENT, state().watchdogState)
        assertEquals(listOf("show:p1:${PipelineProblem.ALERTMANAGER_DOWN}"), notifier.events)

        advance(1_000)
        monitor.onHeartbeat("p1", heartbeat(st = WatchdogStatus.RESOLVED, reason = HeartbeatReason.CHANGE))
        assertEquals("show:p1:${PipelineProblem.PROMETHEUS_DOWN}", notifier.events.last())

        // An older heartbeat does not roll the state back.
        monitor.onHeartbeat("p1", heartbeat(sent = t0.minusSeconds(60), st = WatchdogStatus.FIRING))
        assertEquals(WatchdogState.NOT_REPORTING, state().watchdogState)

        // Push failure outranks the Watchdog.
        profiles.updateState("p1") { it.copy(checkState = CheckState.PUSH_FAILED) }
        assertEquals(PipelineProblem.PUSH_FAILED, CheckPolicy.problem(state()))

        advance(1_000)
        monitor.onHeartbeat("p1", heartbeat(st = WatchdogStatus.FIRING, reason = HeartbeatReason.CHANGE))
        assertEquals("clear:p1", notifier.events.last())
        assertEquals(setOf("wd1"), state().heartbeatFingerprintSet)
    }

    @Test
    fun `heartbeat renews the lease once half of it passed`() = runTest {
        profiles.save(profile)
        val registeredAt = now()
        profiles.updateState("p1") { it.copy(bridgeRegisteredAt = registeredAt, bridgeLeaseExpiresAt = registeredAt + 3_600_000) }

        advance(1_000_000)
        monitor.onHeartbeat("p1", heartbeat())
        assertTrue(sync.events.isEmpty())

        advance(801_000)
        monitor.onHeartbeat("p1", heartbeat())
        assertEquals(listOf("register:p1"), sync.events)
    }

    @Test
    fun `restore re-arms a pending deadline and re-posts problems`() = runTest {
        profiles.save(profile)
        monitor.checkIfDue("p1")
        val requestedAt = now()
        profiles.updateState("p1") { it.copy(watchdogState = WatchdogState.SILENT) }
        alarms.scheduled.clear()
        notifier.events.clear()

        monitor.restoreAll()

        assertEquals(listOf(requestedAt + CheckPolicy.PUSH_WAIT_MS), alarms.scheduled)
        assertEquals(listOf("show:p1:${PipelineProblem.ALERTMANAGER_DOWN}"), notifier.events)
    }

    @Test
    fun `profiles without a bridge are never checked`() = runTest {
        profiles.save(profile.copy(bridgeExternalUrl = ""))
        assertFalse(monitor.checkIfDue("p1"))
        assertTrue(checker.calls.isEmpty())
    }
}

private class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

private class FakeChecker : BridgeChecker {
    val calls = mutableListOf<String>()
    var registerResult: BridgeCallResult = BridgeCallResult.Ok
    var heartbeatResult: BridgeCallResult = BridgeCallResult.Ok

    override suspend fun register(profile: ProfileEntity): BridgeCallResult {
        calls += "register:${profile.id}"
        return registerResult
    }

    override suspend fun requestHeartbeat(profile: ProfileEntity, req: String): BridgeCallResult {
        calls += "heartbeat:${profile.id}:$req"
        return heartbeatResult
    }
}

private class RecordingNotifier : PipelineNotifier {
    val events = mutableListOf<String>()

    override fun showPipelineProblem(profileId: String, profileName: String, problem: PipelineProblem) {
        events += "show:$profileId:$problem"
    }

    override fun clearPipelineProblem(profileId: String) {
        events += "clear:$profileId"
    }
}

private class RecordingSync : SyncTrigger {
    val events = mutableListOf<String>()

    override fun registerWithBridge(profileId: String) {
        events += "register:$profileId"
    }

    override fun syncProfile(profileId: String) {
        events += "sync:$profileId"
    }

    override fun checkBridge(profileId: String, delaySeconds: Long) {
        events += "check:$profileId:$delaySeconds"
    }
}

private class RecordingAlarms : CheckAlarms {
    val scheduled = mutableListOf<Long>()
    val cancelled = mutableListOf<String>()

    override fun schedule(profileId: String, triggerAtMillis: Long) {
        scheduled += triggerAtMillis
    }

    override fun cancel(profileId: String) {
        cancelled += "cancel:$profileId"
    }
}

private class FakeProfileDao : ProfileDao {
    private val profiles = MutableStateFlow<Map<String, ProfileEntity>>(emptyMap())
    private val states = MutableStateFlow<Map<String, ProfileStateEntity>>(emptyMap())

    override fun observeAll(): Flow<List<ProfileEntity>> = profiles.map { it.values.toList() }

    override suspend fun getAll(): List<ProfileEntity> = profiles.value.values.toList()

    override suspend fun get(id: String): ProfileEntity? = profiles.value[id]

    override suspend fun upsert(profile: ProfileEntity) {
        profiles.value += profile.id to profile
    }

    override suspend fun delete(profile: ProfileEntity) {
        profiles.value -= profile.id
        states.value -= profile.id
    }

    override suspend fun getState(profileId: String): ProfileStateEntity? = states.value[profileId]

    override suspend fun getAllStates(): List<ProfileStateEntity> = states.value.values.toList()

    override fun observeStates(): Flow<List<ProfileStateEntity>> = states.map { it.values.toList() }

    override suspend fun upsertState(state: ProfileStateEntity) {
        states.value += state.profileId to state
    }
}
