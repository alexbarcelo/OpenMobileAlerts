package io.github.alexbarcelo.openmobilealerts.api

import io.github.alexbarcelo.openmobilealerts.api.Http.auth
import io.github.alexbarcelo.openmobilealerts.api.Http.fetch
import kotlinx.serialization.Serializable
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/** Client for the bridge device API. */
class BridgeClient(private val http: OkHttpClient) {

    /** The bridge VAPID public key (base64url, uncompressed P-256 point). */
    suspend fun vapidPublicKey(baseUrl: String): String {
        val request = Http.request(Http.join(baseUrl, "/api/v1/vapid")).get().build()
        return Http.decode(VapidResponse.serializer(), http.fetch(request)).publicKey
    }

    /**
     * Creates or updates (by id) this device at the bridge, starting or renewing its lease
     * (protocol §4.3.1). The bridge keeps registrations in memory only, so this must be repeated.
     */
    suspend fun registerDevice(baseUrl: String, apiToken: String, device: DeviceRegistration): Registration {
        val request = Http.request(Http.join(baseUrl, "/api/v1/devices"))
            .auth(HttpAuth.Bearer(apiToken))
            .post(Http.json.encodeToString(DeviceRegistration.serializer(), device).toRequestBody(Http.JSON))
            .build()
        val response = Http.decode(DeviceId.serializer(), http.fetch(request))
        return Registration(response.id, response.ttl?.takeIf { it > 0 })
    }

    suspend fun deleteDevice(baseUrl: String, apiToken: String, deviceId: String) {
        val request = Http.request(Http.join(baseUrl, "/api/v1/devices/$deviceId"))
            .auth(HttpAuth.Bearer(apiToken))
            .delete()
            .build()
        http.fetch(request)
    }

    /** Asks the bridge to send a `test` push to this device. */
    suspend fun sendTestPush(baseUrl: String, apiToken: String, deviceId: String) {
        val request = Http.request(Http.join(baseUrl, "/api/v1/devices/$deviceId/test"))
            .auth(HttpAuth.Bearer(apiToken))
            .post(ByteArray(0).toRequestBody(null))
            .build()
        http.fetch(request)
    }

    /**
     * Asks the bridge to push a `heartbeat` (`reason: request`, echoing [req]) to this device
     * (`POST /api/v1/devices/{id}/heartbeat`). `404` means the bridge does not know the device: register first.
     */
    suspend fun requestHeartbeat(baseUrl: String, apiToken: String, deviceId: String, req: String) {
        val request = Http.request(Http.join(baseUrl, "/api/v1/devices/$deviceId/heartbeat"))
            .auth(HttpAuth.Bearer(apiToken))
            .post(Http.json.encodeToString(HeartbeatRequest.serializer(), HeartbeatRequest(req)).toRequestBody(Http.JSON))
            .build()
        http.fetch(request)
    }

    @Serializable
    internal data class HeartbeatRequest(val req: String)

    @Serializable
    internal data class VapidResponse(val publicKey: String)

    @Serializable
    data class DeviceRegistration(
        val id: String,
        val name: String,
        val endpoint: String,
        val p256dh: String,
        val auth: String,
    )

    /** A registration accepted by the bridge; [ttlSeconds] is the lease length, null if not reported. */
    data class Registration(val id: String, val ttlSeconds: Long?)

    @Serializable
    internal data class DeviceId(val id: String, val ttl: Long? = null)
}
