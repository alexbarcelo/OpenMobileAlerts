package io.github.alexbarcelo.openmobilealerts.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class AlertLinksTest {
    @Test
    fun `alertmanager link filters by labels, alertname first`() {
        val url = AlertLinks.alertmanager(
            "https://am.example.org/am/",
            mapOf("instance" to "db-1:9100", "alertname" to "HighCPU", "job" to "node"),
        )
        val prefix = "https://am.example.org/am/#/alerts?silenced=true&inhibited=true&active=true&filter="
        assertTrue(url, url.startsWith(prefix))
        val filter = URLDecoder.decode(url.removePrefix(prefix), "UTF-8")
        assertEquals("""{alertname="HighCPU",instance="db-1:9100",job="node"}""", filter)
        assertFalse("spaces must not become +", url.contains('+'))
    }

    @Test
    fun `values are escaped and encoded`() {
        val url = AlertLinks.alertmanager("http://am", mapOf("alertname" to "A", "msg" to "say \"hi\" \\ now"))
        assertTrue(url, url.contains("%20"))
        val filter = URLDecoder.decode(url.substringAfter("filter="), "UTF-8")
        assertEquals("""{alertname="A",msg="say \"hi\" \\ now"}""", filter)
    }

    @Test
    fun `web urls`() {
        assertTrue(AlertLinks.isWebUrl("https://runbooks.example.org/HighCPU"))
        assertTrue(AlertLinks.isWebUrl(" http://grafana/d/x "))
        assertFalse(AlertLinks.isWebUrl("see https://x"))
        assertFalse(AlertLinks.isWebUrl("ftp://x"))
        assertFalse(AlertLinks.isWebUrl("CPU above 95%"))
    }
}
