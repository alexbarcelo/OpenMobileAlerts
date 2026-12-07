package io.github.alexbarcelo.openmobilealerts.protocol

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.format.DateTimeParseException

/** Outcome of parsing a decrypted push payload. */
sealed interface ParseResult {
    data class Success(val message: OmaMessage) : ParseResult

    /** The message carries a protocol version this app does not understand; it must be ignored. */
    data class UnsupportedVersion(val version: Int?) : ParseResult

    data class Invalid(val reason: String) : ParseResult
}

/** Parser for OMA v1 push payloads. Unknown JSON fields are ignored. */
object OmaParser {
    const val SUPPORTED_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        explicitNulls = false
    }

    fun parse(payload: ByteArray): ParseResult = parse(payload.toString(Charsets.UTF_8))

    fun parse(payload: String): ParseResult {
        val root = try {
            json.parseToJsonElement(payload) as? JsonObject
        } catch (e: SerializationException) {
            return ParseResult.Invalid("not JSON: ${e.message}")
        } ?: return ParseResult.Invalid("not a JSON object")

        val version = (root["v"])?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
        if (version != SUPPORTED_VERSION) return ParseResult.UnsupportedVersion(version)

        val wire = try {
            json.decodeFromJsonElement(OmaMessageWire.serializer(), root)
        } catch (e: SerializationException) {
            return ParseResult.Invalid("bad message: ${e.message}")
        } catch (e: IllegalArgumentException) {
            return ParseResult.Invalid("bad message: ${e.message}")
        }
        return toMessage(wire)
    }

    private fun toMessage(wire: OmaMessageWire): ParseResult {
        val type = OmaType.fromWire(wire.type)
            ?: return ParseResult.Invalid("unknown type '${wire.type}'")
        val sent = parseInstant(wire.sent) ?: return ParseResult.Invalid("bad sent '${wire.sent}'")
        if (wire.part.size != 2 || wire.part[0] < 1 || wire.part[0] > wire.part[1]) {
            return ParseResult.Invalid("bad part ${wire.part}")
        }
        val items = wire.items.map { item ->
            val status = AlertStatus.fromWire(item.st)
                ?: return ParseResult.Invalid("bad st '${item.st}' for ${item.fp}")
            val start = parseInstant(item.start)
                ?: return ParseResult.Invalid("bad start '${item.start}' for ${item.fp}")
            if (item.fp.isBlank()) return ParseResult.Invalid("empty fp")
            OmaItem(
                fingerprint = item.fp,
                status = status,
                name = item.name,
                severity = item.sev?.takeIf { it.isNotEmpty() },
                summary = item.sum?.takeIf { it.isNotEmpty() },
                labels = item.lbl,
                startsAt = start,
                endsAt = item.end?.let { parseInstant(it) },
                groupKey = item.gk?.takeIf { it.isNotEmpty() },
            )
        }
        return ParseResult.Success(
            OmaMessage(
                type = type,
                sent = sent,
                partIndex = wire.part[0],
                partCount = wire.part[1],
                heartbeat = if (type == OmaType.HEARTBEAT) heartbeat(wire.heartbeat) else null,
                items = items,
            ),
        )
    }

    /** `hb` of a heartbeat. Lenient: a missing `reason` counts as `change`, a missing `wd` as no state. */
    private fun heartbeat(hb: HeartbeatWire?) = OmaHeartbeat(
        reason = HeartbeatReason.fromWire(hb?.reason),
        request = hb?.req?.takeIf { it.isNotEmpty() },
        watchdog = hb?.watchdog?.let { wd ->
            OmaWatchdog(
                status = WatchdogStatus.fromWire(wd.st),
                ageSeconds = wd.age?.takeIf { it >= 0 },
                intervalSeconds = wd.interval?.takeIf { it > 0 },
                timeoutSeconds = wd.timeout?.takeIf { it > 0 },
                fingerprints = wd.fps.filter { it.isNotBlank() },
            )
        },
    )

    private fun parseInstant(value: String): Instant? = try {
        Instant.parse(value)
    } catch (_: DateTimeParseException) {
        try {
            java.time.OffsetDateTime.parse(value).toInstant()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}
