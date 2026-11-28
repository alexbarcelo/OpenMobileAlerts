package io.github.alexbarcelo.openmobilealerts.push

import android.content.Context
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.PushState
import io.github.alexbarcelo.openmobilealerts.api.BridgeClient
import io.github.alexbarcelo.openmobilealerts.connection.ConnectionResolver
import io.github.alexbarcelo.openmobilealerts.connection.Target
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeLeasePolicy
import io.github.alexbarcelo.openmobilealerts.settings.SettingsRepository
import org.unifiedpush.android.connector.UnifiedPush
import java.io.IOException

/**
 * Keeps each profile registered with UnifiedPush (one instance per profile, using the bridge
 * VAPID key) and keeps the resulting endpoint registered with the bridge.
 */
class RegistrationManager(
    private val context: Context,
    private val profiles: ProfileRepository,
    private val bridge: BridgeClient,
    private val resolver: ConnectionResolver,
    private val settings: SettingsRepository,
) {
    fun hasDistributor(): Boolean = UnifiedPush.getAckDistributor(context) != null ||
        UnifiedPush.getSavedDistributor(context) != null

    fun installedDistributors(): List<String> = UnifiedPush.getDistributors(context)

    fun currentDistributor(): String? = UnifiedPush.getAckDistributor(context) ?: UnifiedPush.getSavedDistributor(context)

    fun selectDistributor(packageName: String) = UnifiedPush.saveDistributor(context, packageName)

    /**
     * Refreshes the VAPID key from the bridge when reachable and (re-)registers the UnifiedPush
     * instance. Registering again is harmless: the distributor answers with the current endpoint.
     */
    suspend fun ensurePushRegistration(profile: ProfileEntity) {
        if (!hasDistributor()) {
            profiles.updateState(profile.id) { it.copy(pushState = PushState.NO_DISTRIBUTOR, pushError = null) }
            return
        }
        val fetched = try {
            resolver.withBaseUrl(profile, Target.BRIDGE) { bridge.vapidPublicKey(it) }
        } catch (e: IOException) {
            profiles.updateState(profile.id) { it.copy(bridgeError = e.message) }
            null
        }
        val state = profiles.updateState(profile.id) { current ->
            val vapid = fetched ?: current.vapidPublicKey
            current.copy(
                vapidPublicKey = vapid,
                pushState = when {
                    vapid == null -> PushState.WAITING_FOR_VAPID
                    current.pushState == PushState.REGISTERED && vapid == current.vapidPublicKey ->
                        PushState.REGISTERED
                    else -> PushState.PENDING
                },
            )
        } ?: return
        val vapid = state.vapidPublicKey ?: return
        try {
            UnifiedPush.register(context, instance = profile.id, messageForDistributor = profile.name, vapid = vapid)
        } catch (_: UnifiedPush.VapidNotValidException) {
            // Drop the bad key so the next sync fetches it again instead of reusing it.
            profiles.updateState(profile.id) {
                it.copy(vapidPublicKey = null, pushState = PushState.FAILED, pushError = INVALID_VAPID)
            }
        }
    }

    /**
     * Registers the current endpoint with the bridge, starting or renewing its lease. Returns true
     * on success. Always sends the request: the bridge holds registrations in memory only.
     */
    suspend fun registerWithBridge(profile: ProfileEntity): Boolean {
        val state = profiles.getState(profile.id)
        val endpoint = state.pushEndpoint ?: return false
        val p256dh = state.pushP256dh ?: return false
        val auth = state.pushAuth ?: return false
        val device = BridgeClient.DeviceRegistration(
            id = profile.deviceId,
            name = settings.current().deviceName,
            endpoint = endpoint,
            p256dh = p256dh,
            auth = auth,
        )
        return try {
            val registeredAt = System.currentTimeMillis()
            val registration = resolver.withBaseUrl(profile, Target.BRIDGE) {
                bridge.registerDevice(it, profile.bridgeApiToken, device)
            }
            profiles.updateState(profile.id) {
                it.copy(
                    bridgeRegisteredEndpoint = endpoint,
                    bridgeRegisteredAt = registeredAt,
                    bridgeLeaseExpiresAt = BridgeLeasePolicy.expiresAt(registeredAt, registration.ttlSeconds),
                    bridgeError = null,
                )
            }
            true
        } catch (e: IOException) {
            profiles.updateState(profile.id) { it.copy(bridgeError = e.message) }
            false
        }
    }

    suspend fun sendTestPush(profile: ProfileEntity) {
        resolver.withBaseUrl(profile, Target.BRIDGE) { bridge.sendTestPush(it, profile.bridgeApiToken, profile.deviceId) }
    }

    /** Removes the profile from the distributor and, best effort, from the bridge. */
    suspend fun unregister(profile: ProfileEntity) {
        UnifiedPush.unregister(context, profile.id)
        try {
            resolver.withBaseUrl(profile, Target.BRIDGE) { bridge.deleteDevice(it, profile.bridgeApiToken, profile.deviceId) }
        } catch (_: IOException) {
            // The bridge drops the device by itself once the endpoint is gone (404/410).
        }
    }

    private companion object {
        const val INVALID_VAPID = "invalid VAPID key from bridge"
    }
}
