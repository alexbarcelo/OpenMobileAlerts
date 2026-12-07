package io.github.alexbarcelo.openmobilealerts.push

import android.content.Context
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileRepository
import io.github.alexbarcelo.openmobilealerts.alerts.PushState
import io.github.alexbarcelo.openmobilealerts.api.BridgeClient
import io.github.alexbarcelo.openmobilealerts.api.HttpStatusException
import io.github.alexbarcelo.openmobilealerts.connection.ConnectionResolver
import io.github.alexbarcelo.openmobilealerts.connection.NotReachableException
import io.github.alexbarcelo.openmobilealerts.connection.Target
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeCallResult
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeChecker
import io.github.alexbarcelo.openmobilealerts.heartbeat.BridgeLeasePolicy
import io.github.alexbarcelo.openmobilealerts.heartbeat.CheckPolicy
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
) : BridgeChecker {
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
     * Registers the current endpoint with the bridge, starting or renewing its lease. Always sends the
     * request: the bridge holds registrations in memory only.
     */
    suspend fun registerWithBridge(profile: ProfileEntity): BridgeCallResult {
        val state = profiles.getState(profile.id)
        val endpoint = state.pushEndpoint ?: return BridgeCallResult.Unavailable(NO_ENDPOINT)
        val p256dh = state.pushP256dh ?: return BridgeCallResult.Unavailable(NO_ENDPOINT)
        val auth = state.pushAuth ?: return BridgeCallResult.Unavailable(NO_ENDPOINT)
        val device = BridgeClient.DeviceRegistration(
            id = profile.deviceId,
            name = settings.current().deviceName,
            endpoint = endpoint,
            p256dh = p256dh,
            auth = auth,
        )
        val registeredAt = System.currentTimeMillis()
        var ttlSeconds: Long? = null
        val result = call(profile) { ttlSeconds = bridge.registerDevice(it, profile.bridgeApiToken, device).ttlSeconds }
        profiles.updateState(profile.id) {
            if (result == BridgeCallResult.Ok) {
                it.copy(
                    bridgeRegisteredEndpoint = endpoint,
                    bridgeRegisteredAt = registeredAt,
                    bridgeLeaseExpiresAt = BridgeLeasePolicy.expiresAt(registeredAt, ttlSeconds),
                    bridgeError = null,
                )
            } else {
                it.copy(bridgeError = result.describe())
            }
        }
        return result
    }

    /** Registers on a sync, unless the current endpoint was registered moments ago. */
    suspend fun registerOnSync(profile: ProfileEntity) {
        val state = profiles.getState(profile.id)
        if (state.pushEndpoint == null) return
        if (BridgeLeasePolicy.shouldRegisterOnSync(state.isBridgeRegistered, state.bridgeRegisteredAt, System.currentTimeMillis())) {
            registerWithBridge(profile)
        }
    }

    override suspend fun register(profile: ProfileEntity): BridgeCallResult = registerWithBridge(profile)

    override suspend fun requestHeartbeat(profile: ProfileEntity, req: String): BridgeCallResult =
        call(profile) { bridge.requestHeartbeat(it, profile.bridgeApiToken, profile.deviceId, req) }

    /** Runs a bridge request on the URL the connection mode allows, classifying the outcome. */
    private suspend fun call(profile: ProfileEntity, block: suspend (String) -> Unit): BridgeCallResult = try {
        resolver.withBaseUrl(profile, Target.BRIDGE, block)
        BridgeCallResult.Ok
    } catch (e: NotReachableException) {
        e.unavailable?.let { BridgeCallResult.Unavailable(it.name) }
            ?: BridgeCallResult.Unreachable(e.message ?: "unreachable")
    } catch (e: HttpStatusException) {
        CheckPolicy.classifyStatus(e.code, e.message ?: "HTTP ${e.code}")
    } catch (e: IOException) {
        BridgeCallResult.Unreachable(e.message ?: e.javaClass.simpleName)
    }

    private fun BridgeCallResult.describe(): String? = when (this) {
        BridgeCallResult.Ok -> null
        is BridgeCallResult.Unavailable -> reason
        is BridgeCallResult.Unreachable -> message
        is BridgeCallResult.Rejected -> message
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

        /** No push endpoint (with keys) from the distributor yet. */
        const val NO_ENDPOINT = "NO_ENDPOINT"
    }
}
