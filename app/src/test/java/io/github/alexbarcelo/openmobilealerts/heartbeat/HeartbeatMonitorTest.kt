package io.github.alexbarcelo.openmobilealerts.heartbeat

import io.github.alexbarcelo.openmobilealerts.alerts.HeartbeatState
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileDao
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileStateEntity
import io.github.alexbarcelo.openmobilealerts.alerts.TransactionRunner
import io.github.alexbarcelo.openmobilealerts.notify.PipelineProblem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class HeartbeatMonitorTest {
    private val t0: Instant = Instant.parse("2026-11-28T10:00:00Z")
    private val interval = 900L
    private val grace = 4

    private val clock = MutableClock(t0)
    private val dao = FakeProfileDao()
    private val profiles = ProfileRepository(
        dao,
        object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        },
    )
    private val notifier = RecordingNotifier()
    private val sync = RecordingSync()
    private val alarms = RecordingAlarms()
    private val monitor = HeartbeatMonitor(profiles, notifier, sync, alarms, clock)

    private val profile = ProfileEntity(
        id = "p1",
        name = "prod",
        bridgeExternalUrl = "https://bridge.example.org",
        heartbeatGrace = grace,
    )

    private fun heartbeat(sent: Instant) =
        OmaMessage(OmaType.HEARTBEAT, sent, 1, 1, interval, emptyList())

    private suspend fun setUp(p: ProfileEntity = profile) {
        profiles.save(p)
        monitor.onHeartbeat(p.id, heartbeat(t0))
        notifier.events.clear()
        sync.events.clear()
        alarms.scheduled.clear()
    }

    private fun deadline() = t0.toEpochMilli() + interval * 1000 * grace

    @Test
    fun `alarm past the deadline loses contact and registers again`() = runTest {
        setUp()
        clock.now = Instant.ofEpochMilli(deadline() + 1)

        monitor.onAlarm("p1")

        assertEquals(HeartbeatState.LOST, profiles.getState("p1").heartbeatState)
        assertEquals(listOf("show:p1:${PipelineProblem.LOST_CONTACT}"), notifier.events)
        assertEquals(listOf("register:p1"), sync.events)
        assertEquals(listOf(clock.millis() + interval * 1000), alarms.scheduled)
    }

    @Test
    fun `alarm before the deadline only re-arms`() = runTest {
        setUp()
        clock.now = t0.plusSeconds(60)

        monitor.onAlarm("p1")

        assertEquals(HeartbeatState.OK, profiles.getState("p1").heartbeatState)
        assertTrue(sync.events.isEmpty())
        assertEquals(listOf(deadline()), alarms.scheduled)
    }

    @Test
    fun `while lost every alarm registers again and re-arms`() = runTest {
        setUp()
        clock.now = Instant.ofEpochMilli(deadline() + 1)
        monitor.onAlarm("p1")
        clock.now = clock.now.plusSeconds(interval)
        monitor.onAlarm("p1")

        assertEquals(HeartbeatState.LOST, profiles.getState("p1").heartbeatState)
        assertEquals(listOf("register:p1", "register:p1"), sync.events)
        assertEquals(clock.millis() + interval * 1000, alarms.scheduled.last())
        // The lost-contact notification is posted once, not on every retry.
        assertEquals(1, notifier.events.size)
    }

    @Test
    fun `heartbeat after losing contact recovers and stops retrying`() = runTest {
        setUp(profile.copy(alertmanagerExternalUrl = "https://am.example.org"))
        clock.now = Instant.ofEpochMilli(deadline() + 1)
        monitor.onAlarm("p1")
        sync.events.clear()
        alarms.scheduled.clear()

        monitor.onHeartbeat("p1", heartbeat(clock.now))

        assertEquals(HeartbeatState.OK, profiles.getState("p1").heartbeatState)
        assertEquals("clear:p1", notifier.events.last())
        // Reconciles at once; no further registration.
        assertEquals(listOf("sync:p1"), sync.events)
        assertEquals(listOf(clock.millis() + interval * 1000 * grace), alarms.scheduled)

        // A later alarm before the new deadline does not register again.
        clock.now = clock.now.plusSeconds(60)
        monitor.onAlarm("p1")
        assertEquals(listOf("sync:p1"), sync.events)
    }

    @Test
    fun `heartbeat renews the lease once half of it passed`() = runTest {
        setUp()
        val registeredAt = t0.toEpochMilli()
        profiles.updateState("p1") {
            it.copy(bridgeRegisteredAt = registeredAt, bridgeLeaseExpiresAt = registeredAt + 3_600_000)
        }

        clock.now = t0.plusSeconds(1_000)
        monitor.onHeartbeat("p1", heartbeat(clock.now))
        assertTrue(sync.events.isEmpty())

        clock.now = t0.plusSeconds(1_801)
        monitor.onHeartbeat("p1", heartbeat(clock.now))
        assertEquals(listOf("register:p1"), sync.events)
    }

    @Test
    fun `restore after boot re-arms the retry of a lost profile`() = runTest {
        setUp()
        clock.now = Instant.ofEpochMilli(deadline() + 1)
        monitor.onAlarm("p1")
        notifier.events.clear()
        alarms.scheduled.clear()

        monitor.restoreAll()

        assertEquals(listOf(clock.millis() + interval * 1000), alarms.scheduled)
        assertEquals(listOf("show:p1:${PipelineProblem.LOST_CONTACT}"), notifier.events)
    }

    @Test
    fun `retry period falls back to 15 minutes and has a floor`() {
        assertEquals(900_000L, HeartbeatPolicy.lostRetryAt(0, null))
        assertEquals(60_000L, HeartbeatPolicy.lostRetryAt(0, 5))
        assertEquals(300_000L, HeartbeatPolicy.lostRetryAt(0, 300))
    }
}

private class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    override fun instant(): Instant = now
}

private class RecordingNotifier : PipelineNotifier {
    val events = mutableListOf<String>()

    override fun showHeartbeatLost(profileId: String, profileName: String, problem: PipelineProblem) {
        events += "show:$profileId:$problem"
    }

    override fun clearHeartbeatLost(profileId: String) {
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
}

private class RecordingAlarms : HeartbeatAlarms {
    val scheduled = mutableListOf<Long>()

    override fun schedule(profileId: String, triggerAtMillis: Long) {
        scheduled += triggerAtMillis
    }

    override fun cancel(profileId: String) = Unit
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
