package io.github.alexbarcelo.openmobilealerts.setup

import io.github.alexbarcelo.openmobilealerts.alerts.ProfileEntity
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder

/**
 * Bridge setup data from the QR code that `omabridge` prints (or `omabridge qr`):
 * `openmobilealerts://setup?v=1&token=<api_token>[&external=<url>][&internal=<url>]`, values
 * percent-encoded. Unknown parameters are ignored.
 */
data class SetupLink(
    val token: String,
    val externalUrl: String?,
    val internalUrl: String?,
) {
    val hasUrl: Boolean get() = externalUrl != null || internalUrl != null

    /** Fills the bridge fields of [profile]; URLs absent from the link keep their current value. */
    fun applyTo(profile: ProfileEntity): ProfileEntity = profile.copy(
        bridgeApiToken = token,
        bridgeExternalUrl = externalUrl ?: profile.bridgeExternalUrl,
        bridgeInternalUrl = internalUrl ?: profile.bridgeInternalUrl,
    )

    enum class Error {
        /** Not an `openmobilealerts://setup` link. */
        NOT_A_SETUP_LINK,

        /** A setup link of a version this app does not understand (`v` other than 1, or missing). */
        UNSUPPORTED_VERSION,

        /** No `token`. */
        MISSING_TOKEN,

        /** `external` or `internal` is not an http(s) URL. */
        BAD_URL,
    }

    sealed interface Result {
        data class Ok(val link: SetupLink) : Result

        data class Invalid(val error: Error) : Result
    }

    companion object {
        const val SCHEME = "openmobilealerts"
        const val HOST = "setup"
        const val VERSION = "1"

        fun parse(text: String): Result {
            val uri = try {
                URI(text.trim())
            } catch (_: URISyntaxException) {
                return Result.Invalid(Error.NOT_A_SETUP_LINK)
            }
            if (!uri.scheme.equals(SCHEME, ignoreCase = true) || !uri.host.equals(HOST, ignoreCase = true)) {
                return Result.Invalid(Error.NOT_A_SETUP_LINK)
            }
            val params = query(uri.rawQuery)
            if (params["v"] != VERSION) return Result.Invalid(Error.UNSUPPORTED_VERSION)
            val token = params["token"]?.takeIf { it.isNotBlank() } ?: return Result.Invalid(Error.MISSING_TOKEN)
            val external = params["external"]?.trim()?.takeIf { it.isNotEmpty() }
            val internal = params["internal"]?.trim()?.takeIf { it.isNotEmpty() }
            if (listOfNotNull(external, internal).any { !isHttpUrl(it) }) return Result.Invalid(Error.BAD_URL)
            return Result.Ok(SetupLink(token, external, internal))
        }

        /** Decodes a raw query; the first occurrence of a key wins. */
        private fun query(raw: String?): Map<String, String> {
            if (raw.isNullOrEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (pair in raw.split('&')) {
                if (pair.isEmpty()) continue
                val key = decode(pair.substringBefore('='))
                val value = decode(pair.substringAfter('=', ""))
                if (key != null && value != null) out.putIfAbsent(key, value)
            }
            return out
        }

        private fun decode(s: String): String? = try {
            // The String overload: the Charset one needs API 33.
            URLDecoder.decode(s, "UTF-8")
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun isHttpUrl(s: String): Boolean = try {
            val u = URI(s)
            (u.scheme.equals("http", ignoreCase = true) || u.scheme.equals("https", ignoreCase = true)) && !u.host.isNullOrEmpty()
        } catch (_: URISyntaxException) {
            false
        }
    }
}
