package io.github.alexbarcelo.openmobilealerts.api

import io.github.alexbarcelo.openmobilealerts.alerts.AuthType
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.alerts.RemoteAlert
import io.github.alexbarcelo.openmobilealerts.api.Http.auth
import io.github.alexbarcelo.openmobilealerts.api.Http.fetch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/** Minimal client for the Alertmanager API v2. */
class AlertmanagerClient(private val http: OkHttpClient) {

    /** Active, unsilenced, uninhibited alerts. */
    suspend fun activeAlerts(baseUrl: String, auth: HttpAuth): List<RemoteAlert> {
        val request = Http.request(Http.join(baseUrl, "/api/v2/alerts?active=true&silenced=false&inhibited=false"))
            .auth(auth)
            .header("Accept", "application/json")
            .get()
            .build()
        val body = http.fetch(request)
        return Http.decode(ListSerializer(GettableAlert.serializer()), body).map { it.toRemote() }
    }

    /** Creates a silence and returns its id. */
    suspend fun createSilence(baseUrl: String, auth: HttpAuth, silence: PostableSilence): String {
        val request = Http.request(Http.join(baseUrl, "/api/v2/silences"))
            .auth(auth)
            .post(Http.json.encodeToString(PostableSilence.serializer(), silence).toRequestBody(Http.JSON))
            .build()
        val body = http.fetch(request)
        return Http.decode(SilenceCreated.serializer(), body).silenceID
    }

    @Serializable
    internal data class GettableAlert(
        val fingerprint: String,
        val labels: Map<String, String> = emptyMap(),
        val annotations: Map<String, String> = emptyMap(),
        val startsAt: String,
        val endsAt: String? = null,
        val generatorURL: String? = null,
    ) {
        fun toRemote() = RemoteAlert(
            fingerprint = fingerprint,
            labels = labels,
            annotations = annotations,
            startsAt = Http.timestamp(startsAt),
            endsAt = endsAt?.let { runCatching { Http.timestamp(it) }.getOrNull() },
            generatorUrl = generatorURL?.takeIf { it.isNotBlank() },
        )
    }

    @Serializable
    data class Matcher(
        val name: String,
        val value: String,
        val isRegex: Boolean = false,
        val isEqual: Boolean = true,
    )

    @Serializable
    data class PostableSilence(
        val matchers: List<Matcher>,
        val startsAt: String,
        val endsAt: String,
        val createdBy: String,
        val comment: String,
    )

    @Serializable
    internal data class SilenceCreated(val silenceID: String)

    companion object {
        fun authFor(profile: ProfileEntity): HttpAuth = when (profile.alertmanagerAuth) {
            AuthType.NONE -> HttpAuth.None
            AuthType.BASIC -> HttpAuth.Basic(profile.alertmanagerUsername, profile.alertmanagerPassword)
            AuthType.BEARER -> HttpAuth.Bearer(profile.alertmanagerToken)
        }
    }
}
