package io.github.alexbarcelo.openmobilealerts.alerts

import io.github.alexbarcelo.openmobilealerts.protocol.AlertStatus
import io.github.alexbarcelo.openmobilealerts.protocol.OmaItem
import io.github.alexbarcelo.openmobilealerts.protocol.OmaMessage
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import kotlinx.coroutines.flow.Flow
import java.time.Clock
import java.time.Instant

/**
 * Applies pushed updates and reconciliation results to the local alert store.
 *
 * Invariant: an alert's state only moves forward in `sent` order. An update whose `sent`
 * is not newer than the last applied one is a duplicate or arrived out of order and is ignored.
 */
class AlertRepository(
    private val dao: AlertDao,
    private val tx: TransactionRunner,
    private val sink: AlertSink,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun observeAll(): Flow<List<AlertEntity>> = dao.observeAll()

    fun observe(profileId: String, fingerprint: String): Flow<AlertEntity?> = dao.observe(profileId, fingerprint)

    suspend fun get(profileId: String, fingerprint: String): AlertEntity? = dao.get(profileId, fingerprint)

    /** Applies the items of an `alert` message. Returns the alerts that changed. */
    suspend fun applyPush(profileId: String, message: OmaMessage): List<AlertEntity> {
        require(message.type == OmaType.ALERT) { "not an alert message: ${message.type}" }
        val sent = message.sent.toEpochMilli()
        val effects = tx.run {
            message.items.mapNotNull { item -> applyItem(profileId, item, sent) }
        }
        effects.forEach { it.execute() }
        return effects.map { it.alert }
    }

    private suspend fun applyItem(profileId: String, item: OmaItem, sent: Long): Effect? {
        val existing = dao.get(profileId, item.fingerprint)
        if (existing != null && sent <= existing.lastSent) return null

        val pushLabels = buildMap {
            putAll(item.labels)
            put(RemoteAlert.LABEL_ALERTNAME, item.name)
            item.severity?.let { put(RemoteAlert.LABEL_SEVERITY, it) }
        }
        val completeLabels = existing?.takeIf { it.labelsComplete }?.labels
        val updated = AlertEntity(
            profileId = profileId,
            fingerprint = item.fingerprint,
            status = item.status,
            name = item.name,
            severity = item.severity,
            summary = item.summary ?: existing?.summary,
            labels = completeLabels ?: pushLabels,
            labelsComplete = completeLabels != null,
            annotations = existing?.annotations.orEmpty(),
            startsAt = item.startsAt.toEpochMilli(),
            endsAt = item.endsAt?.toEpochMilli(),
            groupKey = item.groupKey ?: existing?.groupKey,
            generatorUrl = existing?.generatorUrl,
            lastSent = sent,
            updatedAt = existing?.takeIf { it.status == item.status }?.updatedAt ?: clock.millis(),
        )
        dao.upsert(updated)
        return when (item.status) {
            AlertStatus.FIRING -> Effect.Show(updated, alertAgain = existing?.status != AlertStatus.FIRING)
            AlertStatus.RESOLVED -> Effect.Clear(updated)
        }
    }

    /**
     * Reconciles local state with the active alerts reported by Alertmanager.
     *
     * [queriedAt] must be taken before the request was sent: pushes built before it are older
     * than the snapshot and will be ignored afterwards, newer ones still apply.
     */
    suspend fun reconcile(profileId: String, remote: List<RemoteAlert>, queriedAt: Instant): ReconcileResult {
        val stamp = queriedAt.toEpochMilli()
        val now = clock.millis()
        val effects = tx.run {
            val out = mutableListOf<Effect>()
            val remoteByFp = remote.associateBy { it.fingerprint }

            for (local in dao.firing(profileId)) {
                if (local.fingerprint in remoteByFp) continue
                if (local.lastSent > stamp) continue // a push newer than the snapshot wins
                val resolved = local.copy(status = AlertStatus.RESOLVED, lastSent = stamp, updatedAt = now)
                dao.upsert(resolved)
                out += Effect.Clear(resolved)
            }

            for (r in remote) {
                val local = dao.get(profileId, r.fingerprint)
                if (local != null && local.lastSent > stamp) continue
                val wasFiring = local?.status == AlertStatus.FIRING
                val merged = AlertEntity(
                    profileId = profileId,
                    fingerprint = r.fingerprint,
                    status = AlertStatus.FIRING,
                    name = r.name.ifEmpty { local?.name.orEmpty() },
                    severity = r.severity,
                    summary = r.summary?.let(::truncateSummary) ?: local?.summary,
                    labels = r.labels,
                    labelsComplete = true,
                    annotations = r.annotations,
                    startsAt = r.startsAt.toEpochMilli(),
                    endsAt = r.endsAt?.toEpochMilli(),
                    groupKey = local?.groupKey,
                    generatorUrl = r.generatorUrl ?: local?.generatorUrl,
                    lastSent = maxOf(stamp, local?.lastSent ?: 0L),
                    updatedAt = local?.takeIf { wasFiring }?.updatedAt ?: now,
                )
                if (merged != local) dao.upsert(merged)
                if (!wasFiring) out += Effect.Show(merged, alertAgain = true)
            }
            out
        }
        effects.forEach { it.execute() }
        return ReconcileResult(
            resolved = effects.count { it is Effect.Clear },
            added = effects.count { it is Effect.Show },
        )
    }

    suspend fun pruneResolved(olderThan: Instant): Int = dao.deleteResolvedBefore(olderThan.toEpochMilli())

    private sealed interface Effect {
        val alert: AlertEntity

        data class Show(override val alert: AlertEntity, val alertAgain: Boolean) : Effect

        data class Clear(override val alert: AlertEntity) : Effect
    }

    private suspend fun Effect.execute() = when (this) {
        is Effect.Show -> sink.showFiring(alert, alertAgain)
        is Effect.Clear -> sink.clear(alert)
    }

    companion object {
        const val MAX_SUMMARY = 256

        fun truncateSummary(value: String): String =
            if (value.length <= MAX_SUMMARY) value else value.take(MAX_SUMMARY - 1) + "…"
    }
}

data class ReconcileResult(val resolved: Int, val added: Int)
