package io.github.alexbarcelo.openmobilealerts.alerts

import java.net.URLEncoder

/** Links from an alert to web UIs, opened in the external browser. */
object AlertLinks {
    /**
     * The Alertmanager UI (classic `#/alerts` view) filtered to this alert by its labels. Partial
     * labels (pushes) still match: the filter only needs a subset. Silenced and inhibited alerts
     * are included so the alert is found whatever its state.
     */
    fun alertmanager(baseUrl: String, labels: Map<String, String>): String {
        val ordered = labels.entries.sortedWith(
            compareBy<Map.Entry<String, String>> { it.key != RemoteAlert.LABEL_ALERTNAME }.thenBy { it.key },
        )
        val filter = ordered.joinToString(",", prefix = "{", postfix = "}") { (k, v) -> "$k=\"${escape(v)}\"" }
        return baseUrl.trim().trimEnd('/') +
            "/#/alerts?silenced=true&inhibited=true&active=true&filter=" + encode(filter)
    }

    /** True for values worth showing as a link (e.g. `runbook_url` annotations). */
    fun isWebUrl(value: String): Boolean {
        val v = value.trim()
        return (v.startsWith("http://", ignoreCase = true) || v.startsWith("https://", ignoreCase = true)) &&
            v.none { it.isWhitespace() }
    }

    /** Escapes a matcher value: backslash, double quote and newline, as in PromQL strings. */
    private fun escape(v: String): String = v.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")

    /** Percent-encodes a query value, with `%20` for spaces (the String overload works on API 26). */
    private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
