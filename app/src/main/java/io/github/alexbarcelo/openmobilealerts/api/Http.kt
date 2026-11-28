package io.github.alexbarcelo.openmobilealerts.api

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Authentication for HTTP calls. */
sealed interface HttpAuth {
    data object None : HttpAuth

    data class Basic(val username: String, val password: String) : HttpAuth

    data class Bearer(val token: String) : HttpAuth
}

/** Non-2xx answer from a server that was reached. Not retried against other URLs. */
class HttpStatusException(val code: Int, message: String) : IOException("HTTP $code: $message")

/**
 * A 2xx answer whose body is not what the API returns, e.g. a login page from a reverse proxy.
 * An [IOException], so the pull path records it like any other network failure.
 */
class MalformedResponseException(message: String, cause: Throwable? = null) : IOException(message, cause)

object Http {
    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
    }

    val JSON = "application/json; charset=utf-8".toMediaType()

    fun client(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    /** Joins a base URL (which may carry a path prefix) with an absolute API path. */
    fun join(baseUrl: String, path: String): String = baseUrl.trim().trimEnd('/') + path

    /** Adds credentials. A credential that is not a valid header value becomes an [IOException]. */
    fun Request.Builder.auth(auth: HttpAuth): Request.Builder = try {
        when (auth) {
            HttpAuth.None -> this
            is HttpAuth.Basic -> header("Authorization", Credentials.basic(auth.username, auth.password))
            is HttpAuth.Bearer -> header("Authorization", "Bearer ${auth.token}")
        }
    } catch (e: IllegalArgumentException) {
        throw IOException("invalid credentials: ${e.message}", e)
    }

    /**
     * Executes the request and returns the body of a 2xx response. Cancelling the coroutine
     * cancels the call.
     */
    suspend fun OkHttpClient.fetch(request: Request): String {
        val response = newCall(request).await()
        return withContext(Dispatchers.IO) {
            response.use {
                val body = it.body.string()
                if (!it.isSuccessful) throw HttpStatusException(it.code, errorMessage(body).ifEmpty { it.message })
                body
            }
        }
    }

    /** Runs the call without blocking a thread; cancelling the coroutine cancels the call. */
    suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) =
                    cont.resume(response) { _, value, _ -> value.close() }
            },
        )
    }

    /** Decodes a response body; a body of the wrong shape becomes a [MalformedResponseException]. */
    fun <T> decode(deserializer: DeserializationStrategy<T>, body: String): T = try {
        json.decodeFromString(deserializer, body)
    } catch (e: IllegalArgumentException) { // includes SerializationException
        throw MalformedResponseException("unexpected response: ${e.message?.take(200)}", e)
    }

    /** Parses an RFC 3339 timestamp from a response; a bad one is a [MalformedResponseException]. */
    fun timestamp(value: String): Instant = try {
        OffsetDateTime.parse(value).toInstant()
    } catch (e: DateTimeException) {
        throw MalformedResponseException("bad timestamp '$value'", e)
    }

    /** Extracts `{"error":"…"}` from an error body, falling back to the raw text. */
    fun errorMessage(body: String): String {
        val parsed = runCatching {
            (json.parseToJsonElement(body) as? JsonObject)?.get("error")?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        return (parsed ?: body).take(200)
    }

    fun request(url: String): Request.Builder = try {
        Request.Builder().url(url)
    } catch (e: IllegalArgumentException) {
        throw IOException("invalid URL: $url", e)
    }
}
