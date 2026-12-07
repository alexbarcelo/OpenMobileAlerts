package io.github.alexbarcelo.openmobilealerts.alerts

import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import io.github.alexbarcelo.openmobilealerts.protocol.OmaItem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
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
import java.time.ZoneOffset

class AlertRepositoryTest {
    private val profile = "p1"
    private val t0: Instant = Instant.parse("2026-11-27T10:00:00Z")

    private val dao = FakeAlertDao()
    private val sink = RecordingSink()
    private val repo = AlertRepository(
        dao,
        object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        },
        sink,
        Clock.fixed(t0.plusSeconds(3600), ZoneOffset.UTC),
    )

    private fun item(fp: String, status: AlertStatus, name: String = "HighCPU", gk: String? = "g1") = OmaItem(
        fingerprint = fp,
        status = status,
        name = name,
        severity = "critical",
        summary = "summary $fp",
        labels = mapOf("instance" to "db-1"),
        startsAt = t0.minusSeconds(600),
        endsAt = null,
        groupKey = gk,
    )

    private fun alertMsg(sent: Instant, vararg items: OmaItem) =
        OmaMessage(OmaType.ALERT, sent, 1, 1, items.toList())

    @Test
    fun `firing push inserts and notifies`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))

        val stored = dao.get(profile, "a")!!
        assertEquals(AlertStatus.FIRING, stored.status)
        assertEquals(t0.toEpochMilli(), stored.lastSent)
        assertEquals(mapOf("instance" to "db-1", "alertname" to "HighCPU", "severity" to "critical"), stored.labels)
        assertFalse(stored.labelsComplete)
        assertEquals(listOf("show:a:true"), sink.events)
    }

    @Test
    fun `resolved push cancels and keeps history`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        repo.applyPush(profile, alertMsg(t0.plusSeconds(60), item("a", AlertStatus.RESOLVED)))

        assertEquals(AlertStatus.RESOLVED, dao.get(profile, "a")!!.status)
        assertEquals(listOf("show:a:true", "clear:a"), sink.events)
    }

    @Test
    fun `duplicate push is ignored`() = runTest {
        val msg = alertMsg(t0, item("a", AlertStatus.FIRING))
        repo.applyPush(profile, msg)
        val changed = repo.applyPush(profile, msg)

        assertTrue(changed.isEmpty())
        assertEquals(listOf("show:a:true"), sink.events)
    }

    @Test
    fun `older push arriving late is ignored`() = runTest {
        repo.applyPush(profile, alertMsg(t0.plusSeconds(60), item("a", AlertStatus.RESOLVED)))
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))

        assertEquals(AlertStatus.RESOLVED, dao.get(profile, "a")!!.status)
        assertEquals(listOf("clear:a"), sink.events)
    }

    @Test
    fun `ordering uses millisecond precision of sent`() = runTest {
        repo.applyPush(profile, alertMsg(t0.plusMillis(1), item("a", AlertStatus.RESOLVED)))
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        repo.applyPush(profile, alertMsg(t0.plusMillis(2), item("a", AlertStatus.FIRING)))

        assertEquals(AlertStatus.FIRING, dao.get(profile, "a")!!.status)
        assertEquals(listOf("clear:a", "show:a:true"), sink.events)
    }

    @Test
    fun `repeated firing update is applied silently`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        repo.applyPush(profile, alertMsg(t0.plusSeconds(300), item("a", AlertStatus.FIRING)))

        assertEquals(t0.plusSeconds(300).toEpochMilli(), dao.get(profile, "a")!!.lastSent)
        assertEquals(listOf("show:a:true", "show:a:false"), sink.events)
    }

    @Test
    fun `items of one message are applied independently`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        repo.applyPush(
            profile,
            alertMsg(t0.plusSeconds(1), item("a", AlertStatus.RESOLVED), item("b", AlertStatus.FIRING)),
        )
        assertEquals(AlertStatus.RESOLVED, dao.get(profile, "a")!!.status)
        assertEquals(AlertStatus.FIRING, dao.get(profile, "b")!!.status)
    }

    @Test
    fun `profiles are isolated`() = runTest {
        repo.applyPush("p1", alertMsg(t0.plusSeconds(10), item("a", AlertStatus.RESOLVED)))
        repo.applyPush("p2", alertMsg(t0, item("a", AlertStatus.FIRING)))
        assertEquals(AlertStatus.RESOLVED, dao.get("p1", "a")!!.status)
        assertEquals(AlertStatus.FIRING, dao.get("p2", "a")!!.status)
    }

    private fun remote(fp: String, name: String = "Remote") = RemoteAlert(
        fingerprint = fp,
        labels = mapOf("alertname" to name, "severity" to "warning", "instance" to "x", "job" to "node"),
        annotations = mapOf("summary" to "remote summary"),
        startsAt = t0.minusSeconds(60),
        endsAt = null,
    )

    @Test
    fun `reconcile resolves local alerts absent remotely`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        sink.events.clear()

        val result = repo.reconcile(profile, emptyList(), t0.plusSeconds(10))

        assertEquals(ReconcileResult(resolved = 1, added = 0), result)
        assertEquals(AlertStatus.RESOLVED, dao.get(profile, "a")!!.status)
        assertEquals(listOf("clear:a"), sink.events)
    }

    @Test
    fun `reconcile inserts and notifies remote alerts unknown locally`() = runTest {
        val result = repo.reconcile(profile, listOf(remote("r")), t0)

        assertEquals(ReconcileResult(resolved = 0, added = 1), result)
        val stored = dao.get(profile, "r")!!
        assertEquals(AlertStatus.FIRING, stored.status)
        assertTrue(stored.labelsComplete)
        assertEquals("Remote", stored.name)
        assertEquals("warning", stored.severity)
        assertEquals(listOf("show:r:true"), sink.events)
    }

    @Test
    fun `generator url from sync survives later pushes`() = runTest {
        val url = "http://prometheus:9090/graph?g0.expr=up"
        repo.reconcile(profile, listOf(remote("r").copy(generatorUrl = url)), t0)
        assertEquals(url, dao.get(profile, "r")!!.generatorUrl)

        repo.applyPush(profile, alertMsg(t0.plusSeconds(10), item("r", AlertStatus.RESOLVED)))
        assertEquals(url, dao.get(profile, "r")!!.generatorUrl)
    }

    @Test
    fun `reconcile completes labels of known firing alert without notifying again`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.FIRING)))
        sink.events.clear()

        repo.reconcile(profile, listOf(remote("a", name = "HighCPU")), t0.plusSeconds(5))

        val stored = dao.get(profile, "a")!!
        assertTrue(stored.labelsComplete)
        assertEquals("node", stored.labels["job"])
        assertTrue(sink.events.isEmpty())

        // Later pushes keep the complete label set.
        repo.applyPush(profile, alertMsg(t0.plusSeconds(60), item("a", AlertStatus.FIRING)))
        assertEquals("node", dao.get(profile, "a")!!.labels["job"])
    }

    @Test
    fun `push newer than the reconcile snapshot wins`() = runTest {
        repo.applyPush(profile, alertMsg(t0.plusSeconds(20), item("a", AlertStatus.FIRING)))
        sink.events.clear()

        // Snapshot taken before the push was built: absence of "a" must not resolve it.
        repo.reconcile(profile, emptyList(), t0.plusSeconds(10))

        assertEquals(AlertStatus.FIRING, dao.get(profile, "a")!!.status)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun `push older than the reconcile snapshot is ignored`() = runTest {
        repo.reconcile(profile, listOf(remote("a")), t0.plusSeconds(10))
        sink.events.clear()

        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.RESOLVED)))

        assertEquals(AlertStatus.FIRING, dao.get(profile, "a")!!.status)
        assertTrue(sink.events.isEmpty())
    }

    @Test
    fun `reconcile is idempotent`() = runTest {
        repo.reconcile(profile, listOf(remote("r")), t0)
        repo.reconcile(profile, listOf(remote("r")), t0.plusSeconds(60))
        assertEquals(listOf("show:r:true"), sink.events)
    }

    @Test
    fun `reconcile refires a locally resolved alert that is active remotely`() = runTest {
        repo.applyPush(profile, alertMsg(t0, item("a", AlertStatus.RESOLVED)))
        sink.events.clear()

        repo.reconcile(profile, listOf(remote("a")), t0.plusSeconds(10))

        assertEquals(AlertStatus.FIRING, dao.get(profile, "a")!!.status)
        assertEquals(listOf("show:a:true"), sink.events)
    }

    @Test
    fun `reconcile leaves other profiles alone`() = runTest {
        repo.applyPush("p2", alertMsg(t0, item("a", AlertStatus.FIRING)))
        repo.reconcile("p1", emptyList(), t0.plusSeconds(10))
        assertEquals(AlertStatus.FIRING, dao.get("p2", "a")!!.status)
        assertNull(dao.get("p1", "a"))
    }

    @Test
    fun `summary is truncated to 256 characters`() {
        val long = "x".repeat(300)
        val truncated = AlertRepository.truncateSummary(long)
        assertEquals(256, truncated.length)
        assertTrue(truncated.endsWith("…"))
    }
}

private class RecordingSink : AlertSink {
    val events = mutableListOf<String>()

    override suspend fun showFiring(alert: AlertEntity, alertAgain: Boolean) {
        events += "show:${alert.fingerprint}:$alertAgain"
    }

    override suspend fun clear(alert: AlertEntity) {
        events += "clear:${alert.fingerprint}"
    }
}

private class FakeAlertDao : AlertDao {
    private val rows = MutableStateFlow<Map<Pair<String, String>, AlertEntity>>(emptyMap())

    override suspend fun get(profileId: String, fingerprint: String): AlertEntity? = rows.value[profileId to fingerprint]

    override suspend fun upsert(alert: AlertEntity) {
        rows.value = rows.value + ((alert.profileId to alert.fingerprint) to alert)
    }

    override suspend fun firing(profileId: String): List<AlertEntity> =
        rows.value.values.filter { it.profileId == profileId && it.status == AlertStatus.FIRING }

    override fun observeAll(): Flow<List<AlertEntity>> = rows.map { it.values.sortedByDescending(AlertEntity::updatedAt) }

    override fun observe(profileId: String, fingerprint: String): Flow<AlertEntity?> =
        rows.map { it[profileId to fingerprint] }

    override suspend fun deleteResolvedBefore(cutoff: Long): Int {
        val before = rows.value.size
        rows.value = rows.value.filterValues { !(it.status == AlertStatus.RESOLVED && it.updatedAt < cutoff) }
        return before - rows.value.size
    }
}
