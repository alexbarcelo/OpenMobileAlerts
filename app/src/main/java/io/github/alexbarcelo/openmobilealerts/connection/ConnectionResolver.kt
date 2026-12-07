package io.github.alexbarcelo.openmobilealerts.connection

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import io.github.alexbarcelo.openmobilealerts.api.Http
import io.github.alexbarcelo.openmobilealerts.api.Http.await
import io.github.alexbarcelo.openmobilealerts.api.HttpStatusException
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Which server of a profile to reach, and the unauthenticated path used to probe it. */
enum class Target(val healthPath: String) {
    /** Alertmanager health endpoint. */
    ALERTMANAGER("/-/healthy"),

    /** Bridge health endpoint. */
    BRIDGE("/healthz"),
}

/**
 * No configured URL worked. [unavailable] is set when the connection mode allowed no URL at all
 * (nothing was tried), as opposed to every candidate failing.
 */
class NotReachableException(
    message: String,
    cause: Throwable? = null,
    val unavailable: UnavailableReason? = null,
) : IOException(message, cause)

/**
 * Picks the base URL to use for a profile according to its connection mode and the current
 * network. Uses only transport types, so no location permission is required.
 */
class ConnectionResolver(
    context: Context,
    http: OkHttpClient,
) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val probeClient = http.newBuilder()
        .callTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    fun snapshot(): NetworkSnapshot {
        val caps = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
            ?: return NetworkSnapshot(connected = false)
        return NetworkSnapshot(
            connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            ethernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
            cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
            vpn = caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
        )
    }

    fun plan(profile: ProfileEntity, target: Target): ConnectionPlan {
        val (internal, external) = when (target) {
            Target.ALERTMANAGER -> profile.alertmanagerInternalUrl to profile.alertmanagerExternalUrl
            Target.BRIDGE -> profile.bridgeInternalUrl to profile.bridgeExternalUrl
        }
        return ConnectionPolicy.plan(profile.connectionMode, snapshot(), internal, external)
    }

    /** Base URL to open in a browser for [target], or null if none is configured. */
    fun browserBaseUrl(profile: ProfileEntity, target: Target): String? {
        val (internal, external) = when (target) {
            Target.ALERTMANAGER -> profile.alertmanagerInternalUrl to profile.alertmanagerExternalUrl
            Target.BRIDGE -> profile.bridgeInternalUrl to profile.bridgeExternalUrl
        }
        return ConnectionPolicy.browserBaseUrl(profile.connectionMode, snapshot(), internal, external)
    }

    /**
     * Runs [block] against the first usable base URL. Network failures fall through to the
     * next candidate; throws [NotReachableException] when none works.
     */
    suspend fun <T> withBaseUrl(profile: ProfileEntity, target: Target, block: suspend (String) -> T): T {
        val plan = plan(profile, target)
        if (plan is ConnectionPlan.Unavailable) throw NotReachableException(plan.reason.name, unavailable = plan.reason)
        plan as ConnectionPlan.Candidates
        var last: IOException? = null
        for (url in plan.urls) {
            if (url in plan.probed && !probe(url, target)) {
                last = NotReachableException("probe failed: $url")
                continue
            }
            try {
                return block(url)
            } catch (e: NotReachableException) {
                last = e
            } catch (e: IOException) {
                if (e is HttpStatusException) throw e
                last = e
            }
        }
        throw NotReachableException(last?.message ?: "unreachable", last)
    }

    private suspend fun probe(baseUrl: String, target: Target): Boolean {
        val request = try {
            Request.Builder().url(Http.join(baseUrl, target.healthPath)).get().build()
        } catch (_: IllegalArgumentException) {
            return false
        }
        return try {
            probeClient.newCall(request).await().use { it.isSuccessful }
        } catch (_: IOException) {
            false
        }
    }

    companion object {
        const val PROBE_TIMEOUT_SECONDS = 3L
    }
}
