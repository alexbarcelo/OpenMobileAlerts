package io.github.alexbarcelo.openmobilealerts

import android.content.Context
import io.github.alexbarcelo.openmobilealerts.alerts.AlertRepository
import io.github.alexbarcelo.openmobilealerts.alerts.OmaDatabase
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.RoomTransactionRunner
import io.github.alexbarcelo.openmobilealerts.api.AlertmanagerClient
import io.github.alexbarcelo.openmobilealerts.api.BridgeClient
import io.github.alexbarcelo.openmobilealerts.api.Http
import io.github.alexbarcelo.openmobilealerts.connection.ConnectionResolver
import io.github.alexbarcelo.openmobilealerts.heartbeat.HeartbeatMonitor
import io.github.alexbarcelo.openmobilealerts.notify.AlertNotifier
import io.github.alexbarcelo.openmobilealerts.push.RegistrationManager
import io.github.alexbarcelo.openmobilealerts.settings.SettingsRepository
import io.github.alexbarcelo.openmobilealerts.sync.SyncEngine
import io.github.alexbarcelo.openmobilealerts.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency wiring; one instance per process. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val db = OmaDatabase.create(context)
    private val tx = RoomTransactionRunner(db)
    private val http = Http.client()

    val settings = SettingsRepository(context)
    val profiles = ProfileRepository(db.profileDao(), tx)
    val notifier = AlertNotifier(context, profiles)
    val alerts = AlertRepository(db.alertDao(), tx, notifier)
    val resolver = ConnectionResolver(context, http)
    val alertmanager = AlertmanagerClient(http)
    val bridge = BridgeClient(http)
    val registration = RegistrationManager(context, profiles, bridge, resolver, settings)
    val heartbeatMonitor = HeartbeatMonitor(context, profiles, notifier)
    val syncScheduler = SyncScheduler(context)
    val syncEngine = SyncEngine(profiles, alerts, alertmanager, resolver, registration, settings)

    /** Saves a profile and refreshes its registration in the background. */
    suspend fun saveProfile(profile: ProfileEntity) {
        profiles.save(profile)
        heartbeatMonitor.reschedule(profile.id)
        syncScheduler.syncNow(profile.id)
    }

    suspend fun deleteProfile(profile: ProfileEntity) {
        heartbeatMonitor.cancelAlarm(profile.id)
        notifier.clearProfile(profile.id)
        registration.unregister(profile)
        profiles.delete(profile)
    }
}
