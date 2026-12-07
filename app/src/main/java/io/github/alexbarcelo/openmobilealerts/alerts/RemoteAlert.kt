package io.github.alexbarcelo.openmobilealerts.alerts

import java.time.Instant

/** An active alert as returned by the Alertmanager API v2. */
data class RemoteAlert(
    val fingerprint: String,
    val labels: Map<String, String>,
    val annotations: Map<String, String>,
    val startsAt: Instant,
    val endsAt: Instant?,
    /** Prometheus `generatorURL` (link to the rule's expression), if reported. */
    val generatorUrl: String? = null,
) {
    val name: String get() = labels[LABEL_ALERTNAME].orEmpty()
    val severity: String? get() = labels[LABEL_SEVERITY]?.takeIf { it.isNotEmpty() }
    val summary: String?
        get() = (annotations["summary"] ?: annotations["description"])?.takeIf { it.isNotEmpty() }

    companion object {
        const val LABEL_ALERTNAME = "alertname"
        const val LABEL_SEVERITY = "severity"
    }
}
