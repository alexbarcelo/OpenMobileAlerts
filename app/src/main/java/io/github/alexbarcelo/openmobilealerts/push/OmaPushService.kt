package io.github.alexbarcelo.openmobilealerts.push

import android.util.Log
import io.github.alexbarcelo.openmobilealerts.OmaApplication
import io.github.alexbarcelo.openmobilealerts.alerts.PushState
import io.github.alexbarcelo.openmobilealerts.protocol.OmaParser
import io.github.alexbarcelo.openmobilealerts.protocol.OmaType
import io.github.alexbarcelo.openmobilealerts.protocol.ParseResult
import kotlinx.coroutines.launch
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/** Receives UnifiedPush events. The instance name is the profile id. */
class OmaPushService : PushService() {
    private val container get() = (application as OmaApplication).container

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        val keys = endpoint.pubKeySet
        container.appScope.launch {
            container.profiles.updateState(instance) {
                it.copy(
                    pushState = PushState.REGISTERED,
                    pushError = null,
                    pushEndpoint = endpoint.url,
                    pushP256dh = keys?.pubKey,
                    pushAuth = keys?.auth,
                )
            } ?: return@launch
            val profile = container.profiles.get(instance) ?: return@launch
            if (keys == null) {
                Log.w(TAG, "endpoint for ${profile.name} has no Web Push keys; cannot register with bridge")
                return@launch
            }
            // The distributor unbinds this service a few seconds after the callback; the network
            // round trip to the bridge runs in WorkManager, which also retries it.
            container.syncScheduler.registerWithBridge(profile.id)
        }
    }

    override fun onMessage(message: PushMessage, instance: String) {
        if (!message.decrypted) {
            // The bridge encrypted with keys this subscription no longer has (e.g. it holds a stale
            // registration). Registering again sends the current keys; WorkManager coalesces repeats.
            Log.w(TAG, "undecryptable message for $instance; registering with the bridge again")
            container.syncScheduler.registerWithBridge(instance)
            return
        }
        val result = OmaParser.parse(message.content)
        container.appScope.launch {
            val msg = when (result) {
                is ParseResult.Success -> result.message
                is ParseResult.UnsupportedVersion -> {
                    Log.i(TAG, "ignoring message with protocol version ${result.version}")
                    return@launch
                }
                is ParseResult.Invalid -> {
                    Log.w(TAG, "ignoring invalid message: ${result.reason}")
                    return@launch
                }
            }
            val profile = container.profiles.get(instance) ?: return@launch
            when (msg.type) {
                OmaType.ALERT -> container.alerts.applyPush(profile.id, msg)
                OmaType.HEARTBEAT -> container.checkMonitor.onHeartbeat(profile.id, msg)
                OmaType.TEST -> {
                    container.profiles.updateState(profile.id) { it.copy(lastTestAt = System.currentTimeMillis()) }
                    container.notifier.showTestReceived(profile.id, profile.name)
                }
            }
        }
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        container.appScope.launch {
            container.profiles.updateState(instance) {
                it.copy(pushState = PushState.FAILED, pushError = reason.name)
            }
        }
    }

    override fun onUnregistered(instance: String) {
        container.appScope.launch {
            container.profiles.updateState(instance) {
                it.copy(
                    pushState = PushState.UNREGISTERED,
                    pushEndpoint = null,
                    pushP256dh = null,
                    pushAuth = null,
                )
            }
        }
    }

    private companion object {
        const val TAG = "OmaPushService"
    }
}
