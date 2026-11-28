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

    /** Creates or updates (by id) this device at the bridge. */
    suspend fun registerDevice(baseUrl: String, apiToken: String, device: DeviceRegistration): String {
        val request = Http.request(Http.join(baseUrl, "/api/v1/devices"))
            .auth(HttpAuth.Bearer(apiToken))
            .post(Http.json.encodeToString(DeviceRegistration.serializer(), device).toRequestBody(Http.JSON))
            .build()
        return Http.decode(DeviceId.serializer(), http.fetch(request)).id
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

    @Serializable
    internal data class DeviceId(val id: String)
}
