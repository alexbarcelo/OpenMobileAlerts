package io.github.alexbarcelo.openmobilealerts.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Raw JSON shape of an OMA v1 push. Field names are fixed by the protocol. */
@Serializable
internal data class OmaMessageWire(
    @SerialName("v") val version: Int,
    @SerialName("type") val type: String,
    @SerialName("sent") val sent: String,
    @SerialName("part") val part: List<Int>,
    @SerialName("hb") val heartbeat: HeartbeatWire? = null,
    @SerialName("items") val items: List<OmaItemWire>,
)

@Serializable
internal data class HeartbeatWire(
    @SerialName("reason") val reason: String? = null,
    @SerialName("req") val req: String? = null,
    @SerialName("wd") val watchdog: WatchdogWire? = null,
)

@Serializable
internal data class WatchdogWire(
    @SerialName("st") val st: String,
    @SerialName("age") val age: Long? = null,
    @SerialName("interval") val interval: Long? = null,
    @SerialName("timeout") val timeout: Long? = null,
    @SerialName("fps") val fps: List<String> = emptyList(),
)

@Serializable
internal data class OmaItemWire(
    @SerialName("fp") val fp: String,
    @SerialName("st") val st: String,
    @SerialName("name") val name: String,
    @SerialName("sev") val sev: String? = null,
    @SerialName("sum") val sum: String? = null,
    @SerialName("lbl") val lbl: Map<String, String> = emptyMap(),
    @SerialName("start") val start: String,
    @SerialName("end") val end: String? = null,
    @SerialName("gk") val gk: String? = null,
)
